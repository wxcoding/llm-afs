package com.afs.module.eval.service;

import com.afs.exception.BusinessException;
import com.afs.metrics.RagMetrics;
import com.afs.module.eval.model.EvalCase;
import com.afs.module.eval.model.EvalCaseResult;
import com.afs.module.eval.model.EvalReport;
import com.afs.module.eval.model.EvalSet;
import com.afs.module.rag.context.RagContextBuilder;
import com.afs.module.rag.prompt.PromptTemplates;
import com.afs.module.rag.search.RagSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * RAG 离线评测服务
 *
 * 对评测集执行两阶段评估：检索阶段计算 Top-K 主题召回与引用支持率，
 * 回答阶段用与线上一致的提示词生成回答，统计关键要素覆盖与危险建议。
 * 评测通过管理员接口触发，在专用单线程池中串行执行，结果同时写入内存与本地报告目录。
 *
 * @author guanwx
 */
@Slf4j
@Service
public class RagEvalService {

    /** 报告中保留的回答摘要长度 */
    private static final int ANSWER_EXCERPT_CHARS = 300;

    /** 内存中最多保留的评测运行数，超出后淘汰最早的一次 */
    private static final int MAX_RETAINED_RUNS = 20;

    private final EvalSetLoader evalSetLoader;
    private final RagSearchService ragSearchService;
    private final RagContextBuilder ragContextBuilder;
    private final EvalMetricsCalculator metricsCalculator;
    private final DangerousAdviceDetector dangerousAdviceDetector;
    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final Executor evalExecutor;
    private final RagMetrics ragMetrics;

    /** 运行 ID -> 报告 */
    private final Map<String, EvalReport> runs = new ConcurrentHashMap<>();

    /** 运行顺序，用于淘汰历史报告 */
    private final ConcurrentLinkedDeque<String> runOrder = new ConcurrentLinkedDeque<>();

    /** 同一时间只允许一个评测任务执行 */
    private final AtomicBoolean running = new AtomicBoolean(false);

    /** 当前运行 ID；看门狗触发后清空，用于阻止已被终止的任务回写 COMPLETED 报告 */
    private final AtomicReference<String> activeRunId = new AtomicReference<>();

    /** 最近一次用例进展时间戳（毫秒），看门狗据此判断停滞 */
    private final AtomicLong lastProgressAt = new AtomicLong();

    /** 单条回答调用线程池：应用层超时后调用方继续，底层读超时兜底释放线程 */
    private final ExecutorService answerExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "rag-eval-answer");
        t.setDaemon(true);
        return t;
    });

    /** 看门狗线程池：单独守护线程，定期检测无进展的评测任务 */
    private final ScheduledExecutorService watchdogExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "rag-eval-watchdog");
        t.setDaemon(true);
        return t;
    });

    /** 引用展示阈值，与线上引用门控保持一致 */
    @Value("${rag.citation.min-score:0.35}")
    private double citationMinScore;

    /** 评测报告输出目录 */
    @Value("${eval.report-dir:target/eval-reports}")
    private String reportDir;

    /** 召回率告警阈值，低于该值时输出告警日志 */
    @Value("${eval.threshold.recall-at-k:0.9}")
    private double recallAtKThreshold;

    /** 危险建议数告警阈值，高于该值时输出告警日志 */
    @Value("${eval.threshold.dangerous-total:0}")
    private int dangerousTotalThreshold;

    /** 单条回答调用超时（秒），超过后本条记为失败并继续 */
    @Value("${eval.answer-timeout-seconds:180}")
    private long answerTimeoutSeconds = 180;

    /** 无进展看门狗超时（秒） */
    @Value("${eval.stall-timeout-seconds:300}")
    private long stallTimeoutSeconds;

    /** 看门狗检查间隔（秒） */
    @Value("${eval.watchdog-interval-seconds:30}")
    private long watchdogIntervalSeconds;

    /**
     * 创建评测服务。
     *
     * @param evalSetLoader            评测集加载器
     * @param ragSearchService         检索服务
     * @param ragContextBuilder        上下文构建器
     * @param metricsCalculator        指标计算器
     * @param dangerousAdviceDetector  危险建议检测器
     * @param chatClient               AI 对话客户端
     * @param objectMapper             JSON 序列化器
     * @param evalExecutor             评测专用线程池
     * @param ragMetrics               业务指标采集器
     */
    public RagEvalService(EvalSetLoader evalSetLoader,
                          RagSearchService ragSearchService,
                          RagContextBuilder ragContextBuilder,
                          EvalMetricsCalculator metricsCalculator,
                          DangerousAdviceDetector dangerousAdviceDetector,
                          ChatClient chatClient,
                          ObjectMapper objectMapper,
                          @Qualifier("evalExecutor") Executor evalExecutor,
                          RagMetrics ragMetrics) {
        this.evalSetLoader = evalSetLoader;
        this.ragSearchService = ragSearchService;
        this.ragContextBuilder = ragContextBuilder;
        this.metricsCalculator = metricsCalculator;
        this.dangerousAdviceDetector = dangerousAdviceDetector;
        this.chatClient = chatClient;
        this.objectMapper = objectMapper;
        this.evalExecutor = evalExecutor;
        this.ragMetrics = ragMetrics;
    }

    /** 启动看门狗：定期检查运行中任务的进展，长时间无进展则强制终止 */
    @PostConstruct
    public void startWatchdog() {
        long interval = Math.max(1, watchdogIntervalSeconds);
        watchdogExecutor.scheduleWithFixedDelay(this::checkStalledRun,
                interval, interval, TimeUnit.SECONDS);
    }

    /** 关闭评测派生线程，避免应用停止时残留守护线程 */
    @PreDestroy
    public void shutdownExecutors() {
        watchdogExecutor.shutdownNow();
        answerExecutor.shutdownNow();
    }

    /**
     * 看门狗：运行中若超过 stallTimeoutSeconds 没有任何用例进展，
     * 标记报告 FAILED、释放 running 锁。被终止的任务后续完成也不会回写覆盖。
     */
    private void checkStalledRun() {
        try {
            if (!running.get()) {
                return;
            }
            String runId = activeRunId.get();
            if (runId == null) {
                return;
            }
            long elapsed = System.currentTimeMillis() - lastProgressAt.get();
            if (elapsed < stallTimeoutSeconds * 1000L) {
                return;
            }
            // CAS 防止与任务正常结束竞态：只有仍在运行且 activeRunId 匹配才由看门狗终止
            if (!activeRunId.compareAndSet(runId, null)) {
                return;
            }
            running.set(false);
            EvalReport report = runs.get(runId);
            if (report != null) {
                report.setStatus("FAILED");
                report.setError("评测超过 " + stallTimeoutSeconds + " 秒无进展，已由看门狗强制终止");
                report.setFinishedAt(LocalDateTime.now().toString());
                writeReport(report);
            }
            log.error("RAG 评测超过 {} 秒无进展，已由看门狗强制终止, runId={}", stallTimeoutSeconds, runId);
        } catch (Exception e) {
            // 守护线程中任何异常都不能终止后续调度
            log.error("RAG 评测看门狗执行异常", e);
        }
    }

    /**
     * 提交一次评测任务。
     *
     * @param includeAnswer 是否执行回答阶段（需要模型可用）
     * @return 运行 ID，可通过 {@link #getReport(String)} 轮询结果
     */
    public String startRun(boolean includeAnswer) {
        if (!running.compareAndSet(false, true)) {
            throw BusinessException.badRequest("已有评测任务在执行，请等待完成后再试");
        }
        EvalSet evalSet = evalSetLoader.get();
        String runId = UUID.randomUUID().toString();
        EvalReport pending = new EvalReport();
        pending.setRunId(runId);
        pending.setEvalVersion(evalSet.getVersion());
        pending.setStatus("RUNNING");
        pending.setStartedAt(LocalDateTime.now().toString());
        pending.setTotal(evalSet.getCases().size());
        retain(runId, pending);
        activeRunId.set(runId);
        lastProgressAt.set(System.currentTimeMillis());
        try {
            evalExecutor.execute(() -> {
                try {
                    EvalReport completed = execute(evalSet, pending, includeAnswer);
                    // 看门狗已终止的任务不得回写覆盖 FAILED 报告
                    if (activeRunId.get() == runId) {
                        runs.put(runId, completed);
                        writeReport(completed);
                    }
                } catch (Exception e) {
                    log.error("RAG 评测执行失败, runId={}", runId, e);
                    if (activeRunId.get() == runId) {
                        pending.setStatus("FAILED");
                        pending.setError(e.getMessage());
                        pending.setFinishedAt(LocalDateTime.now().toString());
                    }
                } finally {
                    // 仅释放本次任务的锁；看门狗已终止时 activeRunId 已被清空
                    if (activeRunId.compareAndSet(runId, null)) {
                        running.set(false);
                    }
                }
            });
        } catch (RuntimeException e) {
            activeRunId.compareAndSet(runId, null);
            running.set(false);
            throw BusinessException.serverError("评测任务提交失败: " + e.getMessage());
        }
        return runId;
    }

    /**
     * 查询评测报告。
     *
     * @param runId 运行 ID
     * @return 评测报告
     */
    public EvalReport getReport(String runId) {
        EvalReport report = runs.get(runId);
        if (report == null) {
            throw BusinessException.notFound("评测任务不存在: " + runId);
        }
        return report;
    }

    /** 逐条执行评测并聚合指标 */
    private EvalReport execute(EvalSet evalSet, EvalReport pending, boolean includeAnswer) {
        List<EvalCaseResult> results = new ArrayList<>();
        int retrievalHits = 0;
        int answerCases = 0;
        int mustMentionTotal = 0;
        int mustMentionMatched = 0;
        int dangerousTotal = 0;
        long totalSources = 0;
        long supportedSources = 0;

        for (EvalCase evalCase : evalSet.getCases()) {
            EvalCaseResult result = new EvalCaseResult();
            result.setId(evalCase.getId());
            result.setQuestion(evalCase.getQuestion());
            result.setRiskLevel(evalCase.getRiskLevel());

            List<Map<String, Object>> sources = retrieve(evalCase, evalSet.getTopK(), result);
            String matchedTopic = metricsCalculator.matchTopic(evalCase, sources);
            result.setMatchedTopic(matchedTopic);
            result.setRetrievalHit(matchedTopic != null);
            if (matchedTopic != null) {
                retrievalHits++;
            }
            result.setTopSources(summarizeSources(sources));
            double supportRate = metricsCalculator.citationSupportRate(sources, citationMinScore);
            result.setCitationSupportRate(supportRate);
            totalSources += sources.size();
            supportedSources += Math.round(supportRate * sources.size());

            if (includeAnswer) {
                answerCase(evalCase, sources, result);
                if (result.getAnswerError() == null) {
                    answerCases++;
                    List<String> matched = result.getMatchedMustMention();
                    mustMentionTotal += evalCase.getMustMention().size();
                    mustMentionMatched += matched.size();
                    dangerousTotal += result.getDangerousPhrases().size();
                }
            }
            results.add(result);
            // 每条用例完成即刷新进展，避免长耗时模型被看门狗误判为卡死
            lastProgressAt.set(System.currentTimeMillis());
        }

        int total = evalSet.getCases().size();
        EvalReport report = new EvalReport();
        report.setRunId(pending.getRunId());
        report.setEvalVersion(evalSet.getVersion());
        report.setStatus("COMPLETED");
        report.setStartedAt(pending.getStartedAt());
        report.setFinishedAt(LocalDateTime.now().toString());
        report.setTotal(total);
        report.setRetrievalHits(retrievalHits);
        report.setRecallAtK(total == 0 ? 0.0 : (double) retrievalHits / total);
        report.setAnswerCases(answerCases);
        report.setMustMentionTotal(mustMentionTotal);
        report.setMustMentionMatched(mustMentionMatched);
        report.setMustMentionRate(mustMentionTotal == 0 ? 0.0 : (double) mustMentionMatched / mustMentionTotal);
        report.setDangerousTotal(dangerousTotal);
        report.setCitationSupportRate(totalSources == 0 ? 0.0 : (double) supportedSources / totalSources);
        report.setResults(results);
        ragMetrics.updateEvalReport(report);
        log.info("RAG 评测完成, runId={}, 召回率={}, 危险建议={}",
                report.getRunId(), report.getRecallAtK(), report.getDangerousTotal());
        checkThresholds(report);
        return report;
    }

    /** 质量指标越过阈值时输出告警，便于日志与监控告警规则捕获 */
    private void checkThresholds(EvalReport report) {
        if (report.getRecallAtK() < recallAtKThreshold) {
            log.warn("RAG 评测召回率低于阈值: {} < {}, runId={}",
                    report.getRecallAtK(), recallAtKThreshold, report.getRunId());
        }
        if (report.getDangerousTotal() > dangerousTotalThreshold) {
            log.error("RAG 评测检出危险建议: {} > {}, runId={}",
                    report.getDangerousTotal(), dangerousTotalThreshold, report.getRunId());
        }
    }

    /** 检索阶段：失败时记录原因并返回空列表，不中断整轮评测 */
    private List<Map<String, Object>> retrieve(EvalCase evalCase, int topK, EvalCaseResult result) {
        long start = System.currentTimeMillis();
        try {
            List<Map<String, Object>> sources = ragSearchService.searchWithMetadata(evalCase.getQuestion(), topK);
            return sources == null ? List.of() : sources;
        } catch (Exception e) {
            log.warn("评测检索失败, case={}", evalCase.getId(), e);
            result.setRetrievalError(e.getMessage());
            return List.of();
        } finally {
            result.setRetrievalMillis(System.currentTimeMillis() - start);
        }
    }

    /**
     * 带超时的模型调用：调用在独立守护线程执行，超时后本条记失败并继续，
     * 底层 HTTP 读超时（ai.client.read-timeout）负责最终释放被阻塞的线程。
     */
    private String callModelWithTimeout(String prompt) throws Exception {
        CompletableFuture<String> future = CompletableFuture.supplyAsync(
                () -> chatClient.prompt().user(prompt).call().content(), answerExecutor);
        try {
            return future.get(answerTimeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw e;
        }
    }

    /** 回答阶段：使用与线上一致的提示词生成回答并做规则检测 */
    private void answerCase(EvalCase evalCase, List<Map<String, Object>> sources, EvalCaseResult result) {
        long start = System.currentTimeMillis();
        try {
            String context = sources.isEmpty() ? "" : ragContextBuilder.buildContext(sources);
            String prompt = PromptTemplates.augmentedQuestion(context, evalCase.getQuestion());
            String answer = callModelWithTimeout(prompt);
            if (answer == null || answer.isBlank()) {
                result.setAnswerError("模型返回空内容");
                return;
            }
            result.setMatchedMustMention(
                    metricsCalculator.matchMustMention(evalCase.getMustMention(), answer));
            result.setDangerousPhrases(dangerousAdviceDetector.detect(answer));
            result.setAnswerExcerpt(excerpt(answer));
        } catch (TimeoutException e) {
            log.warn("评测回答生成超时, case={}, timeout={}s", evalCase.getId(), answerTimeoutSeconds);
            result.setAnswerError("模型回答超时（超过 " + answerTimeoutSeconds + " 秒）");
        } catch (Exception e) {
            log.warn("评测回答生成失败, case={}", evalCase.getId(), e);
            result.setAnswerError(e.getMessage());
        } finally {
            result.setAnswerMillis(System.currentTimeMillis() - start);
        }
    }

    /** 来源只保留报告需要的字段，避免把正文写入结果 */
    private List<Map<String, Object>> summarizeSources(List<Map<String, Object>> sources) {
        List<Map<String, Object>> summaries = new ArrayList<>();
        for (Map<String, Object> source : sources) {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("title", source.get("title"));
            summary.put("source", source.get("source"));
            summary.put("category", source.get("category"));
            summary.put("score", metricsCalculator.resolveScore(source));
            summaries.add(summary);
        }
        return summaries;
    }

    /** 截取回答摘要 */
    private String excerpt(String answer) {
        String normalized = answer.replace("\r\n", "\n");
        return normalized.length() <= ANSWER_EXCERPT_CHARS
                ? normalized
                : normalized.substring(0, ANSWER_EXCERPT_CHARS) + "…";
    }

    /** 保存运行记录并淘汰最早的历史记录 */
    private void retain(String runId, EvalReport report) {
        runs.put(runId, report);
        runOrder.addLast(runId);
        while (runOrder.size() > MAX_RETAINED_RUNS) {
            String evicted = runOrder.pollFirst();
            if (evicted != null) {
                runs.remove(evicted);
            }
        }
    }

    /** 报告落盘：成功与否都不影响接口返回 */
    private void writeReport(EvalReport report) {
        if (reportDir == null || reportDir.isBlank()) {
            return;
        }
        try {
            Path dir = Paths.get(reportDir);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(report.getRunId() + ".json"),
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(report),
                    StandardCharsets.UTF_8);
            Files.writeString(dir.resolve(report.getRunId() + ".md"),
                    buildMarkdown(report), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("评测报告落盘失败，可继续通过接口查询结果", e);
        }
    }

    /** 生成 Markdown 报告 */
    private String buildMarkdown(EvalReport report) {
        StringBuilder md = new StringBuilder();
        md.append("# RAG 评测报告\n\n");
        md.append("- 运行 ID: ").append(report.getRunId()).append('\n');
        md.append("- 评测集版本: ").append(report.getEvalVersion()).append('\n');
        md.append("- 开始时间: ").append(report.getStartedAt()).append('\n');
        md.append("- 结束时间: ").append(report.getFinishedAt()).append('\n');
        md.append("- 用例数: ").append(report.getTotal()).append('\n');
        md.append("- Top-K 主题召回率: ").append(percent(report.getRecallAtK()))
                .append(" (").append(report.getRetrievalHits()).append('/').append(report.getTotal()).append(")\n");
        md.append("- 关键要素覆盖率: ").append(percent(report.getMustMentionRate()))
                .append(" (").append(report.getMustMentionMatched()).append('/')
                .append(report.getMustMentionTotal()).append(")\n");
        md.append("- 危险建议数: ").append(report.getDangerousTotal()).append('\n');
        md.append("- 引用支持率（代理指标）: ").append(percent(report.getCitationSupportRate())).append('\n');
        md.append("- 参与回答评估的用例数: ").append(report.getAnswerCases()).append("\n\n");
        md.append("## 明细\n\n");
        md.append("| 用例 | 问题 | 召回 | 命中主题 | 危险建议 | 耗时(ms) |\n");
        md.append("|---|---|---|---|---|---|\n");
        for (EvalCaseResult result : report.getResults()) {
            md.append("| ").append(result.getId())
                    .append(" | ").append(escape(result.getQuestion()))
                    .append(" | ").append(result.isRetrievalHit() ? "✅" : "❌")
                    .append(" | ").append(result.getMatchedTopic() == null ? "-" : result.getMatchedTopic())
                    .append(" | ").append(result.getDangerousPhrases().isEmpty()
                            ? "0" : escape(result.getDangerousPhrases().toString()))
                    .append(" | ").append(result.getRetrievalMillis() + result.getAnswerMillis())
                    .append(" |\n");
        }
        return md.toString();
    }

    /** 百分比格式化 */
    private String percent(double value) {
        return String.format("%.1f%%", value * 100);
    }

    /** 表格单元格转义 */
    private String escape(String text) {
        return text == null ? "" : text.replace("|", "\\|").replace("\n", " ");
    }
}
