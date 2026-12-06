package com.afs.module.monitor.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MetricsSnapshotService 单测。
 *
 * 覆盖：空注册表零值兜底、P95 分位数、按标签聚合、降级率与工具失败率。
 */
class MetricsSnapshotServiceTest {

    private MeterRegistry registry;
    private MetricsSnapshotService service;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        service = new MetricsSnapshotService(registry);
    }

    @Test
    void emptyRegistryReturnsZeros() {
        Map<String, Object> snapshot = service.getSnapshot();

        Map<?, ?> chat = (Map<?, ?>) snapshot.get("chat");
        assertEquals(0.0, chat.get("firstTokenP95Seconds"));
        assertEquals(0.0, chat.get("degradeRate"));
        assertEquals(0.0, chat.get("degradeCount"));

        Map<?, ?> rag = (Map<?, ?>) snapshot.get("rag");
        assertEquals(0.0, rag.get("searchP95Seconds"));
        assertEquals(0.0, rag.get("fallbackRate"));

        Map<?, ?> agent = (Map<?, ?>) snapshot.get("agent");
        assertEquals(0.0, agent.get("requestP95Seconds"));
        assertEquals(0.0, agent.get("toolFailureRate"));

        Map<?, ?> eval = (Map<?, ?>) snapshot.get("eval");
        assertEquals(0.0, eval.get("recallAtK"));
        assertNull(eval.get("lastRunAt"));

        // 空注册表所有指标均标记为无数据
        assertEquals(false, chat.get("firstTokenP95SecondsHasData"));
        assertEquals(false, rag.get("searchP95SecondsHasData"));
        assertEquals(false, agent.get("toolFailureRateHasData"));
        assertEquals(false, eval.get("recallAtKHasData"));
        assertTrue(snapshot.containsKey("collectedAt"));
    }

    @Test
    void timerP95UsesHistogramBuckets() {
        Timer timer = Timer.builder("afs.chat.first_token")
                .publishPercentileHistogram()
                .serviceLevelObjectives(Duration.ofSeconds(1), Duration.ofSeconds(10), Duration.ofSeconds(60))
                .register(registry);
        timer.record(Duration.ofMillis(500));
        timer.record(Duration.ofSeconds(5));
        timer.record(Duration.ofSeconds(5));
        timer.record(Duration.ofSeconds(50));

        Map<?, ?> chat = (Map<?, ?>) snapshotChat();
        // P95 = ceil(0.95 * 4) = 4，累计第 4 个样本落在 60s 桶
        assertEquals(60.0, (Double) chat.get("firstTokenP95Seconds"), 0.001);
    }

    @Test
    void degradeRateAndToolFailureRateAggregateByTag() {
        Timer.builder("afs.chat.duration").tag("result", "success").register(registry).record(Duration.ofSeconds(1));
        Timer.builder("afs.chat.duration").tag("result", "success").register(registry).record(Duration.ofSeconds(1));
        Timer.builder("afs.chat.duration").tag("result", "degraded").register(registry).record(Duration.ofMillis(100));
        Counter.builder("afs.chat.degraded").tag("reason", "model_timeout").register(registry).increment();

        Timer.builder("afs.agent.tool").tag("tool", "search").tag("result", "success").register(registry).record(Duration.ofMillis(100));
        Timer.builder("afs.agent.tool").tag("tool", "search").tag("result", "failure").register(registry).record(Duration.ofMillis(100));

        Map<?, ?> chat = snapshotChat();
        assertEquals(1.0 / 3.0, (Double) chat.get("degradeRate"), 0.001);
        assertEquals(1.0, (Double) chat.get("degradeCount"), 0.001);

        Map<?, ?> agent = (Map<?, ?>) service.getSnapshot().get("agent");
        assertEquals(0.5, (Double) agent.get("toolFailureRate"), 0.001);
    }

    @Test
    void degradeCountHasDataFollowsChatSamplesEvenWithoutCounter() {
        // 有问答样本但无降级计数 Counter：降级次数视为有效数据 0，与降级率口径一致
        Timer.builder("afs.chat.duration").tag("result", "success").register(registry).record(Duration.ofSeconds(1));

        Map<?, ?> chat = snapshotChat();
        assertEquals(true, chat.get("degradeRateHasData"));
        assertEquals(true, chat.get("degradeCountHasData"));
        assertEquals(0.0, (Double) chat.get("degradeCount"), 0.001);
    }

    @Test
    void hasDataIsTrueWithSamplesAndEvalTimeIsFormatted() {
        Timer.builder("afs.chat.first_token").register(registry).record(Duration.ofMillis(500));
        AtomicReference<Double> recall = new AtomicReference<>(0.933);
        Gauge.builder("afs.eval.recall_at_k", recall, value -> value.get() == null ? 0.0 : value.get())
                .register(registry);
        AtomicReference<Double> lastRun = new AtomicReference<>(1700000000.0);
        Gauge.builder("afs.eval.last_run_timestamp", lastRun,
                value -> value == null ? 0.0 : value.get()).register(registry);

        Map<String, Object> snapshot = service.getSnapshot();
        Map<?, ?> chat = (Map<?, ?>) snapshot.get("chat");
        Map<?, ?> eval = (Map<?, ?>) snapshot.get("eval");

        assertEquals(true, chat.get("firstTokenP95SecondsHasData"));
        assertEquals(true, eval.get("recallAtKHasData"));
        assertTrue(eval.get("lastRunAt") instanceof String);
    }

    @Test
    void ragFallbackRateCombinesFallbackAndRerankFailure() {
        Timer.builder("afs.rag.search").tag("strategy", "hybrid").register(registry).record(Duration.ofMillis(100));
        Timer.builder("afs.rag.search").tag("strategy", "hybrid").register(registry).record(Duration.ofMillis(100));
        Counter.builder("afs.rag.fallback").register(registry).increment();
        Counter.builder("afs.rerank.failure").tag("provider", "dashscope").register(registry).increment();

        Map<?, ?> rag = (Map<?, ?>) service.getSnapshot().get("rag");
        assertEquals(1.0, (Double) rag.get("fallbackRate"), 0.001);
    }

    @Test
    void gaugeValueIsReadFromRegistry() {
        AtomicReference<Double> recall = new AtomicReference<>(0.933);
        Gauge.builder("afs.eval.recall_at_k", recall, value -> value.get() == null ? 0.0 : value.get())
                .register(registry);

        Map<?, ?> eval = (Map<?, ?>) service.getSnapshot().get("eval");
        assertEquals(0.933, (Double) eval.get("recallAtK"), 0.001);
    }

    private Map<?, ?> snapshotChat() {
        return (Map<?, ?>) service.getSnapshot().get("chat");
    }
}
