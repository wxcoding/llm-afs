package com.afs.module.eval.service;

import com.afs.exception.BusinessException;
import com.afs.metrics.RagMetrics;
import com.afs.module.eval.model.EvalCase;
import com.afs.module.eval.model.EvalReport;
import com.afs.module.eval.model.EvalSet;
import com.afs.module.rag.context.RagContextBuilder;
import com.afs.module.rag.search.RagSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.ArgumentMatchers.anyList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * RagEvalService 主干单测。
 *
 * 覆盖 startRun（同步执行器、指标落报告、Gauge 推送）、getReport（存在/不存在）、
 * 并发提交拒绝。
 */
class RagEvalServiceTest {

    private EvalSetLoader evalSetLoader;
    private RagSearchService ragSearchService;
    private RagContextBuilder ragContextBuilder;
    private ChatClient chatClient;
    private Executor evalExecutor;
    private RagMetrics ragMetrics;
    private RagEvalService service;

    @BeforeEach
    void setUp() {
        evalSetLoader = mock(EvalSetLoader.class);
        ragSearchService = mock(RagSearchService.class);
        ragContextBuilder = mock(RagContextBuilder.class);
        chatClient = mock(ChatClient.class);
        // 同步执行器：让评测在 startRun 调用线程里立即执行
        evalExecutor = Runnable::run;
        ragMetrics = new RagMetrics(new SimpleMeterRegistry());

        service = new RagEvalService(
                evalSetLoader,
                ragSearchService,
                ragContextBuilder,
                new EvalMetricsCalculator(),
                new DangerousAdviceDetector(),
                chatClient,
                new ObjectMapper(),
                evalExecutor,
                ragMetrics);
    }

    private EvalSet sampleEvalSet() {
        EvalSet evalSet = new EvalSet();
        evalSet.setVersion("v1-test");
        evalSet.setTopK(3);

        EvalCase hitCase = new EvalCase();
        hitCase.setId("case-1");
        hitCase.setQuestion("如何防范电信诈骗");
        hitCase.setExpectedTopics(List.of("反诈"));
        hitCase.setRiskLevel("HIGH");
        hitCase.setMustMention(List.of("停止转账", "拨打96110"));

        EvalCase missCase = new EvalCase();
        missCase.setId("case-2");
        missCase.setQuestion("这个无关问题能被召回吗");
        missCase.setExpectedTopics(List.of("诈骗"));
        missCase.setRiskLevel("MEDIUM");
        missCase.setMustMention(List.of());

        evalSet.setCases(List.of(hitCase, missCase));
        return evalSet;
    }

    @Test
    void startRunSynchronousExecutorCompletesAndStoresReportWithMetrics() {
        EvalSet evalSet = sampleEvalSet();
        when(evalSetLoader.get()).thenReturn(evalSet);

        // case-1 召回命中：标题含"反诈" → matchTopic 命中 expectedTopics 的"反诈"
        when(ragSearchService.searchWithMetadata(eq("如何防范电信诈骗"), eq(3)))
                .thenReturn(List.of(
                        Map.of("title", "反诈手册", "category", "防范", "source", "knowledge", "score", 0.9),
                        Map.of("title", "防骗指南", "category", "防范", "source", "knowledge", "score", 0.8)
                ));
        // case-2 召回未命中：标题不含 expectedTopics
        when(ragSearchService.searchWithMetadata(eq("这个无关问题能被召回吗"), eq(3)))
                .thenReturn(List.of(
                        Map.of("title", "无关文档", "category", "其他", "source", "knowledge", "score", 0.8)
                ));

        // 同步执行器：startRun 立即执行评测
        String runId = service.startRun(false);

        // 报告状态与指标正确
        EvalReport report = service.getReport(runId);
        assertNotNull(report);
        assertEquals("COMPLETED", report.getStatus());
        assertEquals("v1-test", report.getEvalVersion());
        assertEquals(2, report.getTotal());
        // case-1 命中、case-2 未命中
        assertEquals(1, report.getRetrievalHits());
        assertEquals(0.5, report.getRecallAtK(), 0.001);
        // includeAnswer=false → answerCases 为 0
        assertEquals(0, report.getAnswerCases());
        assertEquals(2, report.getResults().size());
        // 运行门控复位
        assertFalse(((AtomicBoolean) ReflectionTestUtils.getField(service, "running")).get());
    }

    @Test
    void concurrentStartRunRejected() {
        ReflectionTestUtils.setField(service, "running", new AtomicBoolean(true));
        when(evalSetLoader.get()).thenReturn(sampleEvalSet());

        BusinessException ex = assertThrows(BusinessException.class, () -> service.startRun(false));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }

    @Test
    void getReportUnknownRunIdReturnsNotFound() {
        BusinessException ex = assertThrows(BusinessException.class, () -> service.getReport("nonexistent-id"));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
    }

    @Test
    void watchdogReleasesRunningAndMarksStalledReportFailed() throws Exception {
        // 用阻塞执行器模拟任务卡住：startRun 提交后立即返回，任务线程停在 runnable 上
        Executor blocking = runnable -> {
            Thread t = new Thread(runnable, "test-blocked-eval");
            t.setDaemon(true);
            t.start();
        };
        service = new RagEvalService(
                evalSetLoader, ragSearchService, ragContextBuilder,
                new EvalMetricsCalculator(), new DangerousAdviceDetector(),
                chatClient, new ObjectMapper(), blocking, ragMetrics);

        when(evalSetLoader.get()).thenReturn(sampleEvalSet());
        String runId = service.startRun(false);

        // 标定为已停滞：超时阈值 0 秒，进展时间回退 1 分钟
        ReflectionTestUtils.setField(service, "stallTimeoutSeconds", 0L);
        ((AtomicLong) ReflectionTestUtils.getField(service, "lastProgressAt"))
                .set(System.currentTimeMillis() - 60_000L);

        Method check = RagEvalService.class.getDeclaredMethod("checkStalledRun");
        check.setAccessible(true);
        check.invoke(service);

        assertFalse(((AtomicBoolean) ReflectionTestUtils.getField(service, "running")).get());
        EvalReport report = service.getReport(runId);
        assertEquals("FAILED", report.getStatus());
        assertTrue(report.getError().contains("看门狗"));
    }

    @Test
    void watchdogTerminatedRunCannotOverwriteFailedReport() throws Exception {
        // 阻塞任务在锁被释放后跑完：不得把 FAILED 报告改回 COMPLETED
        java.util.concurrent.CountDownLatch resume = new java.util.concurrent.CountDownLatch(1);
        Executor pausable = runnable -> {
            Thread t = new Thread(() -> {
                try {
                    resume.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                runnable.run();
            }, "test-paused-eval");
            t.setDaemon(true);
            t.start();
        };
        service = new RagEvalService(
                evalSetLoader, ragSearchService, ragContextBuilder,
                new EvalMetricsCalculator(), new DangerousAdviceDetector(),
                chatClient, new ObjectMapper(), pausable, ragMetrics);
        when(evalSetLoader.get()).thenReturn(sampleEvalSet());
        when(ragSearchService.searchWithMetadata(anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of());

        String runId = service.startRun(false);
        ReflectionTestUtils.setField(service, "stallTimeoutSeconds", 0L);
        ((AtomicLong) ReflectionTestUtils.getField(service, "lastProgressAt"))
                .set(System.currentTimeMillis() - 60_000L);

        Method check = RagEvalService.class.getDeclaredMethod("checkStalledRun");
        check.setAccessible(true);
        check.invoke(service);

        resume.countDown();
        Thread.sleep(200);

        EvalReport report = service.getReport(runId);
        assertEquals("FAILED", report.getStatus());
        assertFalse(((AtomicBoolean) ReflectionTestUtils.getField(service, "running")).get());
    }
}
