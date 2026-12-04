package com.afs.module.rag.search;

import com.afs.exception.BusinessException;
import com.afs.metrics.RagMetrics;
import com.afs.module.rag.rerank.RerankService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 编排 RAG 召回与候选重排，并提供检索结果的应用级查询接口。
 * @author guanwx
 */
@RequiredArgsConstructor
@Slf4j
@Service
public class RagSearchService {

    /** 向量库，执行分类限定的相似度检索 */
    private final VectorStore vectorStore;

    /** 检索策略解析器，选择当前可用的检索策略 */
    private final SearchStrategyResolver strategyResolver;

    /** ReRank 重排序服务 */
    private final RerankService rerankService;

    /** RAG 业务指标采集器 */
    private final RagMetrics ragMetrics;

    /** 向量库元数据过滤表达式构造器 */
    private final FilterExpressionBuilder filterBuilder = new FilterExpressionBuilder();

    /** 是否启用 ReRank 重排 */
    @Value("${spring.ai.rerank.enabled:false}")
    private boolean rerankEnabled;

    /** 启用重排时扩大后的候选池大小 */
    @Value("${spring.ai.rerank.candidate-top-k:20}")
    private int rerankCandidateTopK;

    /**
     * 为检索过滤条件生成稳定的缓存 key 片段。
     *
     * <p>按键排序后拼成 {@code k1=v1&k2=v2}，与 Map 实现无关；null/空时返回 "all"。</p>
     *
     * @param filters 过滤条件映射；可为 null
     * @return 可直接拼入缓存 key 的片段
     */
    public static String filterCacheKey(Map<String, Object> filters) {
        if (filters == null || filters.isEmpty()) {
            return "all";
        }
        TreeMap<String, Object> sorted = new TreeMap<>(filters);
        return sorted.entrySet().stream()
                .map(e -> e.getKey() + "=" + String.valueOf(e.getValue()))
                .collect(Collectors.joining("&"));
    }

    /**
     * 检索与查询最相关的文档，不施加来源过滤。
     *
     * <p>委托给 3 参版本，filters 传 null。</p>
     *
     * @param query 用户查询词，不能为空
     * @param topK  最终返回的文档数量，必须大于 0
     * @return 相关文档列表
     */
    public List<Document> searchRelevant(String query, int topK) {
        return searchRelevant(query, topK, null);
    }

    /**
     * 检索与查询最相关的文档，可指定来源过滤。
     *
     * <p>启用重排时会先扩大候选池，再由 ReRank 截断到 topK。
     * 混合检索失败时降级为纯向量检索，保证检索链路可用。</p>
     *
     * @param query   用户查询词，不能为空
     * @param topK    最终返回的文档数量，必须大于 0
     * @param filters 检索过滤条件；null 或空表示不限来源
     * @return 相关文档列表
     */
    public List<Document> searchRelevant(String query, int topK, Map<String, Object> filters) {
        validateRequest(query, topK);
        long startTime = System.currentTimeMillis();
        SearchStrategy strategy = strategyResolver.getStrategy();
        try {
            // 启用重排时扩大召回量，给交叉编码器留出筛选空间
            int retrievalTopK = rerankEnabled ? Math.max(topK, rerankCandidateTopK) : topK;
            List<Document> results = strategy.search(query, filters, retrievalTopK);
            if (rerankEnabled) {
                results = rerankService.rerank(query, results).stream().limit(topK).toList();
            }
            String strategyDesc = rerankEnabled ? strategy.getName() + "+rerank" : strategy.getName();
            long elapsed = System.currentTimeMillis() - startTime;
            ragMetrics.recordRagSearch(elapsed, strategyDesc);
            ragMetrics.recordRagResults(results.size());
            log.info("RAG 检索完成，结果数: {}, 策略: {}, 过滤: {}, 耗时: {}ms",
                    results.size(), strategyDesc, filterCacheKey(filters), elapsed);
            return results;
        } catch (Exception e) {
            log.error("RAG 检索失败，topK: {}, 策略: {}", topK, strategy.getName(), e);
            if (!"vector".equals(strategy.getName())) {
                ragMetrics.recordRagFallback();
                try {
                    SearchStrategy fallback = strategyResolver.getStrategy("vector");
                    log.warn("策略 {} 检索失败，尝试纯向量策略降级", strategy.getName());
                    List<Document> fallbackResults = fallback.search(query, filters, topK);
                    if (fallbackResults == null) {
                        throw new IllegalStateException("纯向量降级策略返回了空引用");
                    }
                    return fallbackResults;
                } catch (Exception fallbackException) {
                    e.addSuppressed(fallbackException);
                    log.error("纯向量检索降级也失败", fallbackException);
                }
            }
            throw new IllegalStateException("RAG 检索失败", e);
        }
    }

    /**
     * 检索并压平为面向前端/提示词的 Map 结构（content、source、title、id、type、category、score）。
     *
     * <p>不施加来源过滤，聊天问答跨来源召回使用此入口。</p>
     *
     * <p>score 是 0~1 的相关性分数（越大越相关），-1 表示本次未取得可信分数。</p>
     */
    @Cacheable(value = "vectorSearch",
            key = "T(com.afs.module.rag.search.CacheKeyBuilder).normalizeQuery(#query) + '_' + #topK + '_all'")
    public List<Map<String, Object>> searchWithMetadata(String query, int topK) {
        String normalized = CacheKeyBuilder.normalizeQuery(query);
        return mapDocuments(searchRelevant(normalized, topK, null));
    }

    /**
     * 检索并压平为面向前端/提示词的 Map 结构，可附加来源过滤。
     *
     * <p>缓存 key 已包含 filters 的规范字符串表示，不同来源不会互相污染。</p>
     */
    @Cacheable(value = "vectorSearch",
            key = "T(com.afs.module.rag.search.CacheKeyBuilder).normalizeQuery(#query) + '_' + #topK + '_' + T(com.afs.module.rag.search.RagSearchService).filterCacheKey(#filters)")
    public List<Map<String, Object>> searchWithMetadata(String query, int topK, Map<String, Object> filters) {
        String normalized = CacheKeyBuilder.normalizeQuery(query);
        return mapDocuments(searchRelevant(normalized, topK, filters));
    }

    /**
     * 将 Document 列表压平为面向前端的 Map 列表。
     */
    private List<Map<String, Object>> mapDocuments(List<Document> documents) {
        return documents.stream()
                .map(document -> {
                    Map<String, Object> result = new HashMap<>();
                    result.put("content", document.getText());
                    result.put("source", String.valueOf(document.getMetadata().getOrDefault("source", "未知来源")));
                    result.put("title", String.valueOf(document.getMetadata().getOrDefault("title", "")));
                    result.put("id", String.valueOf(document.getMetadata().getOrDefault("dbId", "")));
                    result.put("type", String.valueOf(document.getMetadata().getOrDefault("type", "knowledge")));
                    result.put("category", document.getMetadata().getOrDefault("category", ""));
                    result.put("score", resolveRelevanceScore(document));
                    return result;
                })
                .collect(Collectors.toList());
    }

    /**
     * 解析展示用相关性分数。
     *
     * <p>优先使用重排给出的 relevanceScore；重排不可用（如模型未开通）时退回向量余弦相似度，
     * 避免"分数未知"导致引用门控全部放行。混合检索会把 distance 覆写为 RRF 融合分，
     * 不能当作余弦相似度使用，因此只读取专门的 similarity 字段。</p>
     */
    private double resolveRelevanceScore(Document document) {
        Object relevanceScore = document.getMetadata().get("relevanceScore");
        if (relevanceScore instanceof Number number) {
            double score = number.doubleValue();
            return score < 0 ? -1 : Math.min(1.0, score);
        }
        Object similarity = document.getMetadata().get("similarity");
        if (similarity instanceof Number number) {
            double score = number.doubleValue();
            return score < 0 ? -1 : Math.min(1.0, score);
        }
        return -1;
    }

    /**
     * 返回当前检索策略信息（是否启用重排、可用策略、当前策略），用于调试接口。
     */
    public Map<String, Object> getSearchStrategyInfo() {
        Map<String, Object> info = new HashMap<>();
        info.put("reRankEnabled", rerankEnabled);
        info.put("availableStrategies", strategyResolver.getAvailableStrategies());
        info.put("currentStrategy", strategyResolver.getStrategy().getName());
        return info;
    }

    /**
     * 校验检索入参：查询非空、topK 为正数。
     */
    private void validateRequest(String query, int topK) {
        if (query == null || query.isBlank()) {
            throw BusinessException.badRequest("检索查询不能为空");
        }
        if (topK <= 0) {
            throw BusinessException.badRequest("topK 必须大于 0");
        }
    }
}
