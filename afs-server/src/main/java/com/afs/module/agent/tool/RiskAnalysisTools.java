package com.afs.module.agent.tool;

import com.afs.module.knowledge.service.KnowledgeService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 风险研判 Agent 可调用的工具集合
 *
 * <p>工具只做检索和规则判断，不执行任何写操作。检索类工具复用知识库的语义检索，
 * 返回精简后的标题、摘要和分数，避免把整篇文档塞进提示词导致 token 失控。</p>
 *
 * @author guanwx
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class RiskAnalysisTools {

    /** 单条工具结果保留的最大正文字符数 */
    private static final int MAX_CONTENT_CHARS = 220;

    /** 知识库检索服务 */
    private final KnowledgeService knowledgeService;

    /** JSON 序列化工具 */
    private final ObjectMapper objectMapper;

    /** 知识库支持的案例类型，模型传入其他值时忽略类型过滤，避免检索结果为 0 */
    private static final Set<String> CASE_TYPES = Set.of("电信诈骗", "网络诈骗", "情感诈骗", "投资诈骗");

    /** 风险规则：标签、权重、命中关键词 */
    private static final List<RiskRule> RISK_RULES = List.of(
            new RiskRule("要求转入所谓“安全账户”", 25, List.of("安全账户", "安全账号")),
            new RiskRule("声称账户涉嫌洗钱/违法", 20, List.of("涉嫌洗钱", "涉嫌违法", "账户涉案", "资金涉案")),
            new RiskRule("索要短信验证码", 22, List.of("验证码")),
            new RiskRule("要求共享屏幕", 22, List.of("共享屏幕", "屏幕共享")),
            new RiskRule("冒充公检法", 25, List.of("公检法", "检察院", "法院", "警官", "警察")),
            new RiskRule("要求先交保证金/手续费/解冻费", 18, List.of("保证金", "手续费", "解冻费", "解冻金")),
            new RiskRule("刷单返利/垫付诱导", 18, List.of("刷单", "返利", "垫付")),
            new RiskRule("诱导下载不明 APP 或点击链接", 15, List.of("下载APP", "下载App", "安装APP", "不明链接", "点击链接")),
            new RiskRule("要求对家人保密", 12, List.of("不要告诉", "别告诉", "保密")),
            new RiskRule("投资内幕/稳赚/导师带单", 15, List.of("内幕", "稳赚", "导师", "带单")),
            new RiskRule("要求转账或汇款", 15, List.of("转账", "汇款", "打款", "转入", "转钱"))
    );

    /**
     * 检索防诈骗知识库。
     *
     * @param query 检索问题或关键词
     * @return JSON 数组，包含标题、摘要、分数
     */
    @Tool(name = "searchKnowledge", description = "检索防诈骗知识库，适合查询诈骗手法、防范技巧、处置建议")
    public String searchKnowledge(@ToolParam(description = "检索问题或关键词") String query) {
        return summarize(knowledgeService.semanticSearch(query, 5, "knowledge", null));
    }

    /**
     * 检索相似的真实诈骗案例。
     *
     * @param query 案情描述或关键词
     * @param type  可选的案例类型（电信诈骗/网络诈骗/情感诈骗/投资诈骗），为空表示不限
     * @return JSON 数组，包含标题、案例摘要、类型、分数
     */
    @Tool(name = "searchScamCase", description = "检索相似的真实诈骗案例，适合找同类案情用于对比")
    public String searchScamCase(
            @ToolParam(description = "案情描述或关键词") String query,
            @ToolParam(required = false, description = "案例类型，可为空") String type) {
        String caseType = type == null ? null : type.trim();
        // 模型可能编造一个不存在的类型（如“洗钱诈骗”），此时忽略过滤，保证能召回案例
        if (caseType != null && !CASE_TYPES.contains(caseType)) {
            caseType = null;
        }
        return summarize(knowledgeService.semanticSearch(query, 5, "scamcase", caseType));
    }

    /**
     * 对可疑内容做规则化风险分级。
     *
     * <p>这是确定性规则，不依赖模型，返回命中项和分数，便于在回答中解释“为什么判为高危”。</p>
     *
     * @param text 可疑短信、聊天记录或转账描述
     * @return JSON 对象，包含 level、score、signals、advice
     */
    @Tool(name = "assessRisk", description = "对可疑短信、聊天记录或转账描述做风险分级，返回高危/中危/低危和命中话术")
    public String assessRisk(@ToolParam(description = "需要分析的可疑原文") String text) {
        String content = text == null ? "" : text;
        List<String> signals = new ArrayList<>();
        int score = 0;
        for (RiskRule rule : RISK_RULES) {
            if (rule.keywords().stream().anyMatch(content::contains)) {
                signals.add(rule.label());
                score += rule.weight();
            }
        }
        score = Math.min(score, 100);

        String level;
        String advice;
        if (score >= 60) {
            level = "HIGH";
            advice = "高度疑似诈骗，立即停止转账、不要提供验证码或共享屏幕，保留聊天和转账记录，并拨打 96110 或 110 核实。";
        } else if (score >= 25) {
            level = "MEDIUM";
            advice = "存在明显可疑点，先停止操作并通过官方渠道核实对方身份，不要点击陌生链接或下载不明 APP。";
        } else {
            level = "LOW";
            advice = "暂未命中典型诈骗话术，但仍需保持警惕；涉及转账、验证码、陌生链接时务必先核实。";
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("level", level);
        result.put("score", score);
        result.put("signals", signals);
        result.put("advice", advice);
        return toJson(result);
    }

    /**
     * 返回研判报告的结构指引，供模型组织最终输出。
     *
     * @return 报告模板
     */
    @Tool(name = "getReportGuide", description = "获取风险研判报告的结构模板，用于组织最终输出")
    public String getReportGuide() {
        return """
                请按以下结构输出研判报告：
                一、结论：风险等级（高危/中危/低危）+ 一句话判断
                二、可疑点拆解：列出命中的可疑话术，并解释为什么可疑
                三、相似案例：引用检索到的案例标题和关键情节；没有则写“知识库暂无相似案例”
                四、处置建议：给出可立即执行的步骤
                五、引用说明：只引用工具真实返回的内容，不要编造来源
                """;
    }

    /**
     * 将检索结果精简为可放入提示词的摘要列表。
     */
    private String summarize(List<Map<String, Object>> documents) {
        List<Map<String, Object>> results = new ArrayList<>();
        for (Map<String, Object> document : documents) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("title", document.get("title"));
            item.put("content", truncate(String.valueOf(document.get("content"))));
            item.put("type", document.get("type"));
            item.put("category", document.get("category"));
            item.put("score", document.get("score"));
            results.add(item);
        }
        return toJson(results);
    }

    /**
     * 截断过长正文，控制单次工具结果大小。
     */
    private String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= MAX_CONTENT_CHARS ? text : text.substring(0, MAX_CONTENT_CHARS) + "...";
    }

    /**
     * 序列化为 JSON；失败时返回可读的错误 JSON，避免整个 Agent 因工具序列化异常中断。
     */
    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            log.warn("Agent 工具结果序列化失败", e);
            return "{\"error\":\"工具结果序列化失败\"}";
        }
    }

    /**
     * 风险规则定义。
     *
     * @param label    命中后在报告中展示的说明
     * @param weight   命中后的风险分
     * @param keywords 触发该规则的关键词
     */
    private record RiskRule(String label, int weight, List<String> keywords) {
    }
}
