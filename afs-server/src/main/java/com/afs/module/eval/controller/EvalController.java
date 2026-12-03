package com.afs.module.eval.controller;

import com.afs.common.Result;
import com.afs.common.annotation.RequireRole;
import com.afs.module.eval.model.EvalReport;
import com.afs.module.eval.service.RagEvalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * RAG 离线评测控制器
 *
 * 管理员触发评测后异步执行，通过运行 ID 轮询结果。
 * 评测会真实调用检索与模型接口，仅限管理员使用。
 *
 * @author guanwx
 */
@Tag(name = "RAG 评测", description = "基于评测集的检索与回答质量评估接口，仅管理员可用")
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/eval/rag")
public class EvalController {

    /** RAG 评测服务 */
    private final RagEvalService ragEvalService;

    /**
     * 提交一次评测任务。
     *
     * @param includeAnswer 是否执行回答阶段（需要模型可用，默认执行）
     * @return 运行 ID
     */
    @Operation(summary = "提交 RAG 评测任务", description = "异步执行评测集，返回运行 ID 用于轮询结果")
    @RequireRole
    @PostMapping("/run")
    public Result<Map<String, String>> run(
            @Parameter(description = "是否执行回答阶段")
            @RequestParam(defaultValue = "true") boolean includeAnswer) {
        return Result.success(Map.of("runId", ragEvalService.startRun(includeAnswer)));
    }

    /**
     * 查询评测报告。
     *
     * @param runId 运行 ID
     * @return 评测报告，运行中时状态为 RUNNING
     */
    @Operation(summary = "查询评测报告", description = "按运行 ID 查询评测进度与指标")
    @RequireRole
    @GetMapping("/{runId}")
    public Result<EvalReport> get(@Parameter(description = "运行 ID") @PathVariable String runId) {
        return Result.success(ragEvalService.getReport(runId));
    }
}
