package com.afs.metrics;

import com.afs.module.eval.model.EvalReport;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * RAG 业务指标采集器
 *
 * 通过 Micrometer 统一登记指标，由 Actuator 的 /actuator/prometheus 暴露给 Prometheus。
 * 只采集聊天与检索链路的关键指标，避免埋点侵入业务逻辑：
 * <ul>
 *     <li>afs.chat.first_token：首字耗时</li>
 *     <li>afs.chat.duration：整条回答耗时（result=success/degraded）</li>
 *     <li>afs.chat.degraded：降级次数（reason 标签）</li>
 *     <li>afs.rag.search：检索耗时（strategy 标签）</li>
 *     <li>afs.rag.results：单次召回条数</li>
 *     <li>afs.rag.fallback：检索降级次数</li>
 *     <li>afs.rerank.failure：重排失败次数（provider 标签）</li>
 *     <li>afs.eval.*：最近一次离线评测的质量指标（Gauge）</li>
 * </ul>
 *
 * @author guanwx
 */
@Component
public class RagMetrics {

    /** 指标注册表 */
    private final MeterRegistry registry;

    /** 首字耗时 */
    private final Timer chatFirstToken;

    /** 正常回答耗时 */
    private final Timer chatDurationSuccess;

    /** 降级回答耗时 */
    private final Timer chatDurationDegraded;

    /** 单次召回条数 */
    private final DistributionSummary ragResults;

    /** 检索降级次数 */
    private final Counter ragFallback;

    /** 降级原因 -> 计数器 */
    private final Map<String, Counter> chatDegradedCounters = new ConcurrentHashMap<>();

    /** 检索策略 -> 耗时计时器 */
    private final Map<String, Timer> ragSearchTimers = new ConcurrentHashMap<>();

    /** 重排服务商 -> 失败计数器 */
    private final Map<String, Counter> rerankFailureCounters = new ConcurrentHashMap<>();

    /** 最近一次评测的 Top-K 召回率 */
    private final AtomicReference<Double> evalRecallAtK = new AtomicReference<>(0.0);

    /** 最近一次评测的危险建议数 */
    private final AtomicReference<Double> evalDangerousTotal = new AtomicReference<>(0.0);

    /** 最近一次评测的关键要素覆盖率 */
    private final AtomicReference<Double> evalMustMentionRate = new AtomicReference<>(0.0);

    /** 最近一次评测的引用支持率 */
    private final AtomicReference<Double> evalCitationSupportRate = new AtomicReference<>(0.0);

    /** 最近一次评测完成时间（Unix 秒） */
    private final AtomicLong evalLastRunTimestamp = new AtomicLong(0L);

    /**
     * 创建指标采集器并登记全部仪表。
     *
     * @param registry Micrometer 注册表
     */
    public RagMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.chatFirstToken = Timer.builder("afs.chat.first_token")
                .description("从发起模型请求到首个有效内容块的耗时")
                .publishPercentileHistogram()
                // 慢模型首字常达数十秒，扩展 SLA 桶避免 P95 被默认 30s 上界截断
                .serviceLevelObjectives(
                        Duration.ofSeconds(1), Duration.ofSeconds(3), Duration.ofSeconds(5),
                        Duration.ofSeconds(10), Duration.ofSeconds(20), Duration.ofSeconds(30),
                        Duration.ofSeconds(60), Duration.ofSeconds(120))
                .register(registry);
        this.chatDurationSuccess = Timer.builder("afs.chat.duration")
                .description("单次聊天回答的总耗时")
                .tag("result", "success")
                .publishPercentileHistogram()
                // 回答耗时同样会超过默认 30s 上界，扩展 SLA 桶避免 P95 被截断
                .serviceLevelObjectives(
                        Duration.ofSeconds(1), Duration.ofSeconds(3), Duration.ofSeconds(5),
                        Duration.ofSeconds(10), Duration.ofSeconds(20), Duration.ofSeconds(30),
                        Duration.ofSeconds(60), Duration.ofSeconds(120))
                .register(registry);
        this.chatDurationDegraded = Timer.builder("afs.chat.duration")
                .description("单次聊天回答的总耗时")
                .tag("result", "degraded")
                .publishPercentileHistogram()
                .serviceLevelObjectives(
                        Duration.ofSeconds(1), Duration.ofSeconds(3), Duration.ofSeconds(5),
                        Duration.ofSeconds(10), Duration.ofSeconds(20), Duration.ofSeconds(30),
                        Duration.ofSeconds(60), Duration.ofSeconds(120))
                .register(registry);
        this.ragResults = DistributionSummary.builder("afs.rag.results")
                .description("单次检索返回的文档条数")
                .register(registry);
        this.ragFallback = Counter.builder("afs.rag.fallback")
                .description("检索超时或策略降级的次数")
                .register(registry);

        Gauge.builder("afs.eval.recall_at_k", evalRecallAtK,
                        value -> value.get() == null ? 0.0 : value.get())
                .description("最近一次完成的 RAG 评测的 Top-K 主题召回率")
                .register(registry);
        Gauge.builder("afs.eval.dangerous", evalDangerousTotal,
                        value -> value.get() == null ? 0.0 : value.get())
                .description("最近一次完成的 RAG 评测检出的危险建议数")
                .register(registry);
        Gauge.builder("afs.eval.must_mention_rate", evalMustMentionRate,
                        value -> value.get() == null ? 0.0 : value.get())
                .description("最近一次完成的 RAG 评测的关键要素覆盖率")
                .register(registry);
        Gauge.builder("afs.eval.citation_support_rate", evalCitationSupportRate,
                        value -> value.get() == null ? 0.0 : value.get())
                .description("最近一次完成的 RAG 评测的引用支持率")
                .register(registry);
        Gauge.builder("afs.eval.last_run_timestamp", evalLastRunTimestamp, AtomicLong::get)
                .description("最近一次完成的 RAG 评测时间（Unix 秒）")
                .register(registry);
    }

    /**
     * 记录首字耗时。
     *
     * @param millis 从请求发起到首个内容块的毫秒数
     */
    public void recordChatFirstToken(long millis) {
        chatFirstToken.record(millis, TimeUnit.MILLISECONDS);
    }

    /**
     * 记录回答总耗时。
     *
     * @param millis   总毫秒数
     * @param degraded 是否为降级回答
     */
    public void recordChatDuration(long millis, boolean degraded) {
        (degraded ? chatDurationDegraded : chatDurationSuccess)
                .record(millis, TimeUnit.MILLISECONDS);
    }

    /**
     * 记录一次问答降级：模型调用失败或返回空内容，未生成模型回答，
     * 改为返回兜底文案（如检索摘录、故障提示）的次数。
     *
     * @param reason 降级原因标签：empty_stream / model_unpurchased / model_auth /
     *               model_rate_limited / model_timeout / model_http_&lt;status&gt; / model_error
     */
    public void recordChatDegraded(String reason) {
        chatDegradedCounters.computeIfAbsent(reason == null ? "unknown" : reason,
                key -> Counter.builder("afs.chat.degraded")
                        .description("问答降级次数：模型失败或空内容后返回兜底回答")
                        .tag("reason", key)
                        .register(registry)).increment();
    }

    /**
     * 记录一次检索耗时。
     *
     * @param millis   检索毫秒数
     * @param strategy 检索策略（如 hybrid、hybrid+rerank）
     */
    public void recordRagSearch(long millis, String strategy) {
        String tag = strategy == null ? "unknown" : strategy;
        ragSearchTimers.computeIfAbsent(tag,
                        key -> Timer.builder("afs.rag.search")
                                .description("RAG 检索耗时")
                                .tag("strategy", key)
                                .publishPercentileHistogram()
                                .register(registry))
                .record(millis, TimeUnit.MILLISECONDS);
    }

    /**
     * 记录一次检索返回的文档条数。
     *
     * @param count 文档条数
     */
    public void recordRagResults(int count) {
        ragResults.record(Math.max(0, count));
    }

    /** 记录一次检索降级（超时或策略回退）。 */
    public void recordRagFallback() {
        ragFallback.increment();
    }

    /**
     * 记录一次重排失败。
     *
     * @param provider 重排服务商
     */
    public void recordRerankFailure(String provider) {
        String tag = provider == null ? "unknown" : provider;
        rerankFailureCounters.computeIfAbsent(tag,
                key -> Counter.builder("afs.rerank.failure")
                        .description("ReRank 调用失败次数")
                        .tag("provider", key)
                        .register(registry)).increment();
    }

    /**
     * 用最近一次完成的评测报告刷新质量指标。
     *
     * @param report 评测报告
     */
    public void updateEvalReport(EvalReport report) {
        if (report == null) {
            return;
        }
        evalRecallAtK.set(report.getRecallAtK());
        evalDangerousTotal.set((double) report.getDangerousTotal());
        evalMustMentionRate.set(report.getMustMentionRate());
        evalCitationSupportRate.set(report.getCitationSupportRate());
        evalLastRunTimestamp.set(System.currentTimeMillis() / 1000L);
    }
}
