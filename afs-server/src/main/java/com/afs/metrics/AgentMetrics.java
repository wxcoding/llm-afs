package com.afs.metrics;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Agent 深度研判指标采集器
 *
 * <p>与 {@link RagMetrics} 分开登记，避免快速问答链路和研判链路的指标互相污染：</p>
 * <ul>
 *     <li>afs.agent.request：单次研判耗时（result=success/degraded）</li>
 *     <li>afs.agent.steps：单次研判实际工具调用轮数</li>
 *     <li>afs.agent.tool：单次工具执行耗时（tool + result 标签）</li>
 * </ul>
 *
 * @author guanwx
 */
@Component
public class AgentMetrics {

    /** 指标注册表 */
    private final MeterRegistry registry;

    /** 单次研判的工具调用轮数 */
    private final DistributionSummary steps;

    /** 研判结果 -> 耗时计时器 */
    private final Map<String, Timer> requestTimers = new ConcurrentHashMap<>();

    /** 工具名 + 结果 -> 耗时计时器 */
    private final Map<String, Timer> toolTimers = new ConcurrentHashMap<>();

    /**
     * 创建指标采集器并登记固定指标。
     *
     * @param registry Micrometer 注册表
     */
    public AgentMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.steps = DistributionSummary.builder("afs.agent.steps")
                .description("深度研判实际工具调用轮数")
                .register(registry);
    }

    /**
     * 记录一次研判请求的耗时。
     *
     * @param millis 耗时毫秒
     * @param result 结果（success/degraded）
     */
    public void recordRequest(long millis, String result) {
        requestTimers.computeIfAbsent(result,
                        key -> Timer.builder("afs.agent.request")
                                .description("深度研判请求耗时")
                                .tag("result", key)
                                .publishPercentileHistogram()
                                .register(registry))
                .record(millis, TimeUnit.MILLISECONDS);
    }

    /**
     * 记录一次研判的工具调用轮数。
     *
     * @param count 轮数
     */
    public void recordSteps(int count) {
        steps.record(count);
    }

    /**
     * 记录一次工具执行耗时与结果。
     *
     * @param tool     工具名
     * @param success  是否成功
     * @param millis   耗时毫秒
     */
    public void recordTool(String tool, boolean success, long millis) {
        String result = success ? "success" : "failure";
        String key = tool + "|" + result;
        toolTimers.computeIfAbsent(key,
                        k -> Timer.builder("afs.agent.tool")
                                .description("Agent 工具执行耗时")
                                .tag("tool", tool)
                                .tag("result", result)
                                .register(registry))
                .record(millis, TimeUnit.MILLISECONDS);
    }
}
