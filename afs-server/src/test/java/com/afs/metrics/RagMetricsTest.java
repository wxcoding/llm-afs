package com.afs.metrics;

import com.afs.module.eval.model.EvalReport;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RagMetrics 单元测试
 *
 * 校验业务指标登记、计数累积与评测 Gauge 刷新。
 */
class RagMetricsTest {

    private SimpleMeterRegistry registry;
    private RagMetrics ragMetrics;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        ragMetrics = new RagMetrics(registry);
    }

    // 评测完成后，Gauge 反映最近一次报告的质量指标与完成时间
    @Test
    void updateEvalReportRefreshesGauges() {
        EvalReport report = new EvalReport();
        report.setRecallAtK(0.85);
        report.setDangerousTotal(2);
        report.setMustMentionRate(0.75);
        report.setCitationSupportRate(0.9);

        ragMetrics.updateEvalReport(report);

        assertEquals(0.85, registry.get("afs.eval.recall_at_k").gauge().value(), 1e-9);
        assertEquals(2.0, registry.get("afs.eval.dangerous_total").gauge().value(), 1e-9);
        assertEquals(0.75, registry.get("afs.eval.must_mention_rate").gauge().value(), 1e-9);
        assertEquals(0.9, registry.get("afs.eval.citation_support_rate").gauge().value(), 1e-9);
        assertTrue(registry.get("afs.eval.last_run_timestamp").gauge().value() > 0);
    }

    // 空报告不改变已有 Gauge 值
    @Test
    void nullReportKeepsPreviousGaugeValues() {
        EvalReport report = new EvalReport();
        report.setRecallAtK(0.7);
        ragMetrics.updateEvalReport(report);

        ragMetrics.updateEvalReport(null);

        assertEquals(0.7, registry.get("afs.eval.recall_at_k").gauge().value(), 1e-9);
    }

    // 降级次数按原因分标签累计
    @Test
    void chatDegradedCountersAreTaggedByReason() {
        ragMetrics.recordChatDegraded("model_auth");
        ragMetrics.recordChatDegraded("model_auth");
        ragMetrics.recordChatDegraded("empty_stream");

        assertEquals(2.0,
                registry.get("afs.chat.degraded").tag("reason", "model_auth").counter().count(), 1e-9);
        assertEquals(1.0,
                registry.get("afs.chat.degraded").tag("reason", "empty_stream").counter().count(), 1e-9);
    }

    // 正常/降级耗时分别计入不同标签
    @Test
    void chatDurationIsSplitByResult() {
        ragMetrics.recordChatDuration(1200, false);
        ragMetrics.recordChatDuration(300, true);

        assertEquals(1L, registry.get("afs.chat.duration").tag("result", "success").timer().count());
        assertEquals(1L, registry.get("afs.chat.duration").tag("result", "degraded").timer().count());
        assertEquals(1.2,
                registry.get("afs.chat.duration").tag("result", "success")
                        .timer().totalTime(TimeUnit.SECONDS), 1e-6);
    }

    // 检索耗时按策略分标签，返回条数计入分布摘要，降级与重排失败分别累计
    @Test
    void ragAndRerankMetricsAreRecorded() {
        ragMetrics.recordRagSearch(800, "hybrid+rerank");
        ragMetrics.recordRagResults(5);
        ragMetrics.recordRagFallback();
        ragMetrics.recordRerankFailure("dashscope");
        ragMetrics.recordChatFirstToken(650);

        assertEquals(1L, registry.get("afs.rag.search").tag("strategy", "hybrid+rerank").timer().count());
        assertEquals(5.0, registry.get("afs.rag.results").summary().totalAmount(), 1e-9);
        assertEquals(1.0, registry.get("afs.rag.fallback").counter().count(), 1e-9);
        assertEquals(1.0,
                registry.get("afs.rerank.failure").tag("provider", "dashscope").counter().count(), 1e-9);
        assertEquals(1L, registry.get("afs.chat.first_token").timer().count());
    }
}
