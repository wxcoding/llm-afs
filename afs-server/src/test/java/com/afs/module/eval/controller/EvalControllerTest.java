package com.afs.module.eval.controller;

import com.afs.exception.BusinessException;
import com.afs.exception.GlobalExceptionHandler;
import com.afs.module.eval.model.EvalReport;
import com.afs.module.eval.service.RagEvalService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * EvalController 单元测试
 *
 * 基于 MockMvc standalone 模式验证评测任务的提交、查询与任务不存在时的 404 响应。
 */
class EvalControllerTest {

    private MockMvc mockMvc;

    private RagEvalService ragEvalService;

    @BeforeEach
    void setUp() {
        ragEvalService = mock(RagEvalService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new EvalController(ragEvalService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    // 提交评测：返回运行 ID
    @Test
    void runReturnsRunId() throws Exception {
        when(ragEvalService.startRun(true)).thenReturn("run-1");

        mockMvc.perform(post("/api/eval/rag/run").param("includeAnswer", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.runId").value("run-1"));
    }

    // 查询报告：返回报告内容
    @Test
    void getReturnsReport() throws Exception {
        EvalReport report = new EvalReport();
        report.setRunId("run-1");
        report.setStatus("COMPLETED");
        when(ragEvalService.getReport("run-1")).thenReturn(report);

        mockMvc.perform(get("/api/eval/rag/run-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));
    }

    // 未知运行 ID：返回 404
    @Test
    void getUnknownRunReturnsNotFound() throws Exception {
        when(ragEvalService.getReport("missing"))
                .thenThrow(BusinessException.notFound("评测任务不存在: missing"));

        mockMvc.perform(get("/api/eval/rag/missing"))
                .andExpect(status().isNotFound());
    }
}
