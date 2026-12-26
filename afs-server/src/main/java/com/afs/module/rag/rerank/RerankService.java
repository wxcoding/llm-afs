package com.afs.module.rag.rerank;

import com.afs.metrics.RagMetrics;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * ReRank 重排序服务
 * 
 * 使用交叉编码器对候选文档进行精细化打分，提升检索准确率
 * 
 * 解决的问题：
 * 1. 向量检索和全文关键词检索的初步结果可能不够精确
 * 2. 需要更精细的 query-document 相关性评估
 * 
 * 实现原理：
 * 1. 交叉编码器：同时将 query 和 document 输入模型
 * 2. 输出一个相关性分数（0-1 之间）
 * 3. 按分数重新排序
 * 
 * 使用场景：
 * - 混合检索后的结果需要进一步优化
 * - 对回答质量要求较高的场景
 * - 需要精准匹配的场景
 * 
 * @author guanwx
 */
@Slf4j
@Service
public class RerankService {

    /**
     * 是否启用 ReRank
     */
    @Value("${spring.ai.rerank.enabled:false}")
    private boolean rerankEnabled;

    /**
     * DashScope ReRank API Endpoint（北京地域）
     */
    @Value("${spring.ai.rerank.dashscope.endpoint:https://dashscope.aliyuncs.com/api/v1/services/rerank/text-rerank/text-rerank}")
    private String dashScopeEndpoint;

    /**
     * DashScope API Key（与 chat/embedding 共用百炼 Key）
     */
    @Value("${spring.ai.rerank.dashscope.api-key:}")
    private String dashScopeApiKey;

    /**
     * DashScope ReRank 模型名
     */
    @Value("${spring.ai.rerank.dashscope.model:qwen3-rerank}")
    private String dashScopeModel;

    /**
     * ReRank 返回的 Top N 结果
     */
    @Value("${spring.ai.rerank.top-n:3}")
    private int rerankTopN;

    /**
     * ReRank 失败后的熔断冷却秒数，避免接口异常时每个请求都重复等待超时
     */
    @Value("${spring.ai.rerank.circuit-breaker-seconds:60}")
    private long circuitBreakerSeconds = 60;

    /**
     * ReRank 熔断截止时间（毫秒时间戳），当前时间小于该值时直接返回原始召回顺序
     */
    private volatile long circuitOpenUntil = 0;

    /**
     * RestTemplate 用于调用外部 API
     */
    private final RestTemplate restTemplate;

    /**
     * RAG 业务指标采集器
     */
    private final RagMetrics ragMetrics;

    /**
     * 创建 ReRank 服务并注入 HTTP 客户端。
     *
     * @param restTemplate 调用外部 ReRank API 使用的 RestTemplate
     * @param ragMetrics   业务指标采集器
     */
    public RerankService(RestTemplate restTemplate, RagMetrics ragMetrics) {
        this.restTemplate = restTemplate;
        this.ragMetrics = ragMetrics;
    }

    /**
     * ReRank 重排序主方法
     * 
     * @param query 用户查询
     * @param candidates 候选文档列表（通常是混合检索的结果）
     * @return 重排序后的文档列表
     */
    public List<Document> rerank(String query, List<Document> candidates) {
        if (!rerankEnabled) {
            // 如果未启用 ReRank，直接返回原始结果
            return candidates;
        }

        if (candidates == null || candidates.isEmpty()) {
            return Collections.emptyList();
        }
        if (rerankTopN <= 0) {
            throw new IllegalArgumentException("ReRank top-n 必须大于 0");
        }

        long now = System.currentTimeMillis();
        if (now < circuitOpenUntil) {
            log.debug("ReRank 熔断中，保留原始召回顺序，剩余 {}ms 后重试", circuitOpenUntil - now);
            return candidates;
        }

        try {
            List<Document> reranked = rerankWithDashScope(query, candidates);
            circuitOpenUntil = 0;
            return reranked;
        } catch (Exception e) {
            long cooldownMs = TimeUnit.SECONDS.toMillis(Math.max(1, circuitBreakerSeconds));
            circuitOpenUntil = System.currentTimeMillis() + cooldownMs;
            ragMetrics.recordRerankFailure("dashscope");
            log.warn("DashScope ReRank 调用失败，{} 秒内保留原始召回顺序", circuitBreakerSeconds, e);
            return candidates;
        }
    }

    /**
     * 使用阿里云百炼 DashScope ReRank API 进行重排序
     *
     * API 文档: https://help.aliyun.com/zh/model-studio/text-rerank-api
     *
     * 请求格式:
     * {
     *   "model": "qwen3-rerank",
     *   "input": { "query": "用户查询", "documents": ["文档1", "..."] },
     *   "parameters": { "top_n": 5 }
     * }
     *
     * 响应格式:
     * {
     *   "output": { "results": [ {"index": 0, "relevance_score": 0.93}, ... ] },
     *   "usage": { "total_tokens": 79 }
     * }
     */
    private List<Document> rerankWithDashScope(String query, List<Document> candidates) {
        if (dashScopeApiKey == null || dashScopeApiKey.isEmpty()) {
            throw new IllegalStateException("DashScope ReRank API Key 未配置");
        }
        if (restTemplate == null) {
            throw new IllegalStateException("ReRank HTTP 客户端未配置");
        }

        Map<String, Object> input = new HashMap<>();
        input.put("query", query);
        input.put("documents", candidates.stream()
                .map(Document::getText)
                .collect(Collectors.toList()));

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("top_n", Math.min(rerankTopN, candidates.size()));

        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("model", dashScopeModel);
        requestBody.put("input", input);
        requestBody.put("parameters", parameters);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(dashScopeApiKey);

        HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);

        ResponseEntity<Map<String, Object>> response = restTemplate.exchange(
                dashScopeEndpoint,
                HttpMethod.POST,
                request,
                new ParameterizedTypeReference<>() { }
        );

        Map<String, Object> body = response.getBody();
        if (body == null || !(body.get("output") instanceof Map)) {
            throw new IllegalStateException("DashScope ReRank 响应缺少 output 对象");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> output = (Map<String, Object>) body.get("output");
        List<Document> rerankedDocs = parseResults(output, candidates);
        log.info("DashScope ReRank 完成 - 模型: {}, 输入: {}, 输出: {}",
                dashScopeModel, candidates.size(), rerankedDocs.size());
        return rerankedDocs;
    }

    /**
     * 解析 ReRank 响应的 results 列表：按 index 映射回候选文档，校验索引越界与重复，截断到 topN。
     */
    private List<Document> parseResults(Map<String, Object> responseBody, List<Document> candidates) {
        if (responseBody == null || !(responseBody.get("results") instanceof List<?> results)) {
            throw new IllegalStateException("ReRank 响应缺少 results 列表");
        }

        List<Document> reranked = new ArrayList<>();
        Set<Integer> seenIndexes = new HashSet<>();
        for (Object item : results) {
            if (!(item instanceof Map<?, ?> result) || !(result.get("index") instanceof Number indexValue)) {
                throw new IllegalStateException("ReRank 响应包含无效的结果项");
            }
            int index = indexValue.intValue();
            if (index < 0 || index >= candidates.size() || !seenIndexes.add(index)) {
                throw new IllegalStateException("ReRank 响应包含越界或重复的候选索引");
            }
            // 把重排给出的相关性分数写入元数据，供展示层按阈值过滤来源
            double relevanceScore = result.get("relevance_score") instanceof Number number
                    ? number.doubleValue()
                    : -1;
            reranked.add(withRelevanceScore(candidates.get(index), relevanceScore));
            if (reranked.size() == rerankTopN) {
                break;
            }
        }
        if (reranked.isEmpty()) {
            throw new IllegalStateException("ReRank 响应没有有效候选结果");
        }
        return reranked;
    }

    /**
     * 复制文档并附加重排相关性分数，保留原有元数据；
     * 分数为 -1 表示本次重排未返回分数，展示层据此跳过阈值过滤。
     */
    private Document withRelevanceScore(Document document, double relevanceScore) {
        Map<String, Object> metadata = new HashMap<>(document.getMetadata());
        metadata.put("relevanceScore", relevanceScore);
        return Document.builder()
                .id(document.getId())
                .text(document.getText())
                .metadata(metadata)
                .build();
    }

}
