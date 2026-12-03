package com.afs.module.eval.service;

import com.afs.module.eval.model.EvalCase;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * EvalMetricsCalculator 单元测试
 *
 * 覆盖：主题命中只匹配元数据、关键要素匹配、引用支持率对未知分数的处理。
 */
class EvalMetricsCalculatorTest {

    private final EvalMetricsCalculator calculator = new EvalMetricsCalculator();

    // 标题包含期望主题：命中
    @Test
    void matchesTopicFromTitle() {
        EvalCase evalCase = buildCase(List.of("公检法", "安全账户"));
        assertEquals("公检法", calculator.matchTopic(evalCase,
                List.of(source("冒充公检法诈骗防范", "冒充诈骗", 0.9))));
    }

    // 仅正文包含主题但元数据不含：不算命中，避免召回率虚高
    @Test
    void doesNotMatchTopicFromContentOnly() {
        EvalCase evalCase = buildCase(List.of("安全账户"));
        Map<String, Object> source = source("无关标题", "其他分类", 0.9);
        source.put("content", "这里提到了安全账户这个词");
        assertNull(calculator.matchTopic(evalCase, List.of(source)));
    }

    // 空召回：不命中
    @Test
    void emptySourcesNotMatched() {
        assertNull(calculator.matchTopic(buildCase(List.of("刷单")), List.<Map<String, Object>>of()));
    }

    // 关键要素按包含关系匹配，且不区分大小写
    @Test
    void matchesMustMentionElements() {
        assertEquals(List.of("96110", "转账"),
                calculator.matchMustMention(List.of("96110", "转账", "合同"),
                        "请立即停止转账，并拨打 96110 核实。"));
    }

    // 未知分数（-1）视为可用来源，与线上引用门控口径一致
    @Test
    void citationSupportRateTreatsUnknownScoreAsSupported() {
        List<Map<String, Object>> sources = List.of(
                source("a", "x", 0.8),
                source("b", "x", 0.1),
                source("c", "x", -1));
        assertEquals(2.0 / 3, calculator.citationSupportRate(sources, 0.35), 1e-6);
    }

    // 无来源时支持率为 0
    @Test
    void citationSupportRateEmptyIsZero() {
        assertTrue(calculator.citationSupportRate(List.<Map<String, Object>>of(), 0.35) == 0.0);
    }

    private EvalCase buildCase(List<String> topics) {
        EvalCase evalCase = new EvalCase();
        evalCase.setExpectedTopics(topics);
        return evalCase;
    }

    private Map<String, Object> source(String title, String category, double score) {
        Map<String, Object> source = new HashMap<>();
        source.put("title", title);
        source.put("category", category);
        source.put("source", "知识库");
        source.put("score", score);
        return source;
    }
}
