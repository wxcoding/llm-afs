package com.afs.module.monitor.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.CountAtBucket;
import io.micrometer.core.instrument.distribution.HistogramSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 运行指标快照服务
 *
 * 直接从 Micrometer 的 MeterRegistry 读取当前内存指标，汇总为业务可读的快照，
 * 不依赖 Prometheus / Grafana，适用于本地、VM 等无外部监控栈的环境。
 *
 * <p>所有数值均为「自应用启动以来累计」口径，与 Grafana 的 5 分钟滑动窗口不同。</p>
 *
 * @author guanwx
 */
@RequiredArgsConstructor
@Service
public class MetricsSnapshotService {

    /** 指标注册表 */
    private final MeterRegistry registry;

    /** P95 分位点 */
    private static final double P95 = 0.95;

    /**
     * 读取全部运行指标快照。
     *
     * @return 分组后的指标快照
     */
    public Map<String, Object> getSnapshot() {
        Map<String, Object> result = new LinkedHashMap<>();

        Map<String, Object> chat = new LinkedHashMap<>();
        chat.put("firstTokenP95Seconds", timerP95("afs.chat.first_token"));
        chat.put("firstTokenP95SecondsHasData", timerHasSamples("afs.chat.first_token"));
        chat.put("answerP95SuccessSeconds", timerP95WithTag("afs.chat.duration", "result", "success"));
        chat.put("answerP95SuccessSecondsHasData", timerHasSamplesWithTag("afs.chat.duration", "result", "success"));
        chat.put("answerP95DegradedSeconds", timerP95WithTag("afs.chat.duration", "result", "degraded"));
        chat.put("answerP95DegradedSecondsHasData", timerHasSamplesWithTag("afs.chat.duration", "result", "degraded"));
        chat.put("degradeRate", degradeRate());
        chat.put("degradeRateHasData", timerHasSamples("afs.chat.duration"));
        chat.put("degradeCount", counterSum("afs.chat.degraded"));
        chat.put("degradeCountHasData", counterRegistered("afs.chat.degraded"));
        result.put("chat", chat);

        Map<String, Object> rag = new LinkedHashMap<>();
        rag.put("searchP95Seconds", timerP95("afs.rag.search"));
        rag.put("searchP95SecondsHasData", timerHasSamples("afs.rag.search"));
        rag.put("fallbackRate", ragFallbackRate());
        rag.put("fallbackRateHasData", timerHasSamples("afs.rag.search"));
        result.put("rag", rag);

        Map<String, Object> agent = new LinkedHashMap<>();
        agent.put("requestP95Seconds", timerP95("afs.agent.request"));
        agent.put("requestP95SecondsHasData", timerHasSamples("afs.agent.request"));
        agent.put("toolFailureRate", toolFailureRate());
        agent.put("toolFailureRateHasData", timerHasSamples("afs.agent.tool"));
        result.put("agent", agent);

        boolean evalHasData = evalHasData();
        Map<String, Object> eval = new LinkedHashMap<>();
        eval.put("recallAtK", gaugeValue("afs.eval.recall_at_k"));
        eval.put("recallAtKHasData", evalHasData);
        eval.put("dangerousTotal", gaugeValue("afs.eval.dangerous"));
        eval.put("dangerousTotalHasData", evalHasData);
        eval.put("mustMentionRate", gaugeValue("afs.eval.must_mention_rate"));
        eval.put("mustMentionRateHasData", evalHasData);
        eval.put("citationSupportRate", gaugeValue("afs.eval.citation_support_rate"));
        eval.put("citationSupportRateHasData", evalHasData);
        eval.put("lastRunAt", formatEvalLastRunAt());
        result.put("eval", eval);

        result.put("collectedAt", LocalDateTime.now().toString());
        return result;
    }

    /** 问答降级率：降级次数 / 回答总次数，无样本时为 0 */
    private double degradeRate() {
        double degraded = counterSum("afs.chat.degraded");
        double total = timerCount("afs.chat.duration");
        return total == 0 ? 0.0 : degraded / total;
    }

    /** 检索降级/重排失败速率：(降级次数 + 重排失败次数) / 检索总次数，无样本时为 0 */
    private double ragFallbackRate() {
        double failure = counterSum("afs.rag.fallback") + counterSum("afs.rerank.failure");
        double total = timerCount("afs.rag.search");
        return total == 0 ? 0.0 : failure / total;
    }

    /** Agent 工具失败率：失败次数 / 工具调用总次数，无样本时为 0 */
    private double toolFailureRate() {
        double failure = 0;
        double total = 0;
        for (Timer timer : registry.find("afs.agent.tool").timers()) {
            total += timer.count();
            if ("failure".equals(timer.getId().getTag("result"))) {
                failure += timer.count();
            }
        }
        return total == 0 ? 0.0 : failure / total;
    }

    /** 无标签 Timer 的 P95（秒） */
    private double timerP95(String name) {
        Timer timer = registry.find(name).timer();
        return timer == null ? 0.0 : percentileSeconds(timer.takeSnapshot());
    }

    /** 按标签过滤的 Timer 的 P95（秒） */
    private double timerP95WithTag(String name, String tagKey, String tagValue) {
        Timer timer = registry.find(name).tag(tagKey, tagValue).timer();
        return timer == null ? 0.0 : percentileSeconds(timer.takeSnapshot());
    }

    /** Timer 是否有样本（区分「无数据」与「真实为 0」） */
    private boolean timerHasSamples(String name) {
        Timer timer = registry.find(name).timer();
        return timer != null && timer.count() > 0;
    }

    /** 按标签过滤的 Timer 是否有样本 */
    private boolean timerHasSamplesWithTag(String name, String tagKey, String tagValue) {
        Timer timer = registry.find(name).tag(tagKey, tagValue).timer();
        return timer != null && timer.count() > 0;
    }

    /** Counter 是否已注册（值为 0 也算有效数据） */
    private boolean counterRegistered(String name) {
        return !registry.find(name).counters().isEmpty();
    }

    /** 评测指标是否有数据：最近一次评测时间戳大于 0 */
    private boolean evalHasData() {
        return gaugeValue("afs.eval.last_run_timestamp") > 0;
    }

    /** 最近一次评测时间（ISO 字符串），未评测过返回 null */
    private String formatEvalLastRunAt() {
        double epochSecond = gaugeValue("afs.eval.last_run_timestamp");
        if (epochSecond <= 0) {
            return null;
        }
        return LocalDateTime.ofInstant(Instant.ofEpochSecond((long) epochSecond), ZoneId.systemDefault()).toString();
    }

    /** Timer 总记录次数 */
    private long timerCount(String name) {
        long count = 0;
        for (Timer timer : registry.find(name).timers()) {
            count += timer.count();
        }
        return count;
    }

    /** Counter 求和（含所有标签组合），未注册时返回 0 */
    private double counterSum(String name) {
        double sum = 0;
        for (Counter counter : registry.find(name).counters()) {
            sum += counter.count();
        }
        return sum;
    }

    /** Gauge 取值，未注册时返回 0 */
    private double gaugeValue(String name) {
        Gauge gauge = registry.find(name).gauge();
        return gauge == null ? 0.0 : gauge.value();
    }

    /**
     * 从 histogram 桶计数求 P95（秒），口径与 Grafana 的 histogram_quantile 一致：
     * histogramCounts 中每个 bucket 的 count 是「小于等于该上界」的累计计数，
     * 找到累计计数首次达到 95% 的桶，返回其有限上界；落入 +Inf 桶时返回最大有限上界。
     */
    private double percentileSeconds(HistogramSnapshot snapshot) {
        CountAtBucket[] buckets = snapshot.histogramCounts();
        if (buckets.length == 0 || snapshot.count() == 0) {
            return 0.0;
        }
        double target = Math.ceil(P95 * snapshot.count());
        double lastFiniteBound = 0;
        for (CountAtBucket bucket : buckets) {
            double bound = bucket.bucket();
            if (Double.isInfinite(bound)) {
                break;
            }
            lastFiniteBound = bound;
            if (bucket.count() >= target) {
                return bound / 1_000_000_000.0;
            }
        }
        return lastFiniteBound / 1_000_000_000.0;
    }
}
