package com.afs.module.scamcase.controller;

import com.afs.common.PageResult;
import com.afs.common.annotation.RequireRole;
import com.afs.common.Result;
import com.afs.common.constant.Roles;
import com.afs.enums.ContentStatus;
import com.afs.exception.BusinessException;
import com.afs.module.knowledge.service.KnowledgeService;
import com.afs.module.scamcase.entity.CaseAudit;
import com.afs.module.scamcase.entity.ScamCase;
import com.afs.module.scamcase.service.ScamCaseService;
import com.afs.security.AuthInterceptor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 诈骗案例管理控制器
 *
 * 提供诈骗案例的增删改查接口，支持按类型筛选；写操作仅管理员可用
 *
 * @author guanwx
 */
@Tag(name = "诈骗案例管理", description = "诈骗案例的增删改查，支持按类型筛选")
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/cases")
public class ScamCaseController {

    /** 诈骗案例服务 */
    private final ScamCaseService scamCaseService;

    /** 知识服务，复用其语义检索能力代理案例库搜索 */
    private final KnowledgeService knowledgeService;

    // ==================== CRUD ====================

    /**
     * 获取案例列表，可按案例类型筛选
     *
     * @param type 案例类型（可选），为空时返回全部案例
     * @return 案例列表
     */
    @Operation(summary = "获取案例列表", description = "支持按案例类型筛选，如'电信诈骗'、'网络诈骗'等")
    @GetMapping
    public Result<List<ScamCase>> getCases(
            @Parameter(description = "案例类型") @RequestParam(required = false) String type,
            HttpServletRequest request) {
        boolean admin = Roles.ADMIN.equals(request.getAttribute(AuthInterceptor.ROLE_ATTRIBUTE));
        List<ScamCase> cases;
        if (type != null && !type.isEmpty()) {
            cases = scamCaseService.getCasesByType(type);
        } else {
            cases = scamCaseService.getAllCases();
        }
        // 待审核/已拒绝的案例只对管理员可见，避免普通用户把未发布内容当成正式案例
        if (!admin) {
            cases = cases.stream()
                    .filter(c -> ContentStatus.ACTIVE.getCode().equals(c.getStatus()))
                    .toList();
        }
        return Result.success(cases);
    }

    /**
     * 服务端分页获取案例列表，筛选条件下推 SQL
     *
     * @param pageNum  页号，默认 1
     * @param pageSize 每页大小，默认 10
     * @param type     案例类型筛选
     * @param status   状态筛选（匹配 status 或 vector_status）
     * @param keyword  关键词搜索
     * @return 分页结果
     */
    @Operation(summary = "服务端分页获取案例列表", description = "支持按类型、状态、关键词筛选，按更新时间倒序")
    @GetMapping("/page")
    public Result<PageResult<ScamCase>> getCasePage(
            @Parameter(description = "页号") @RequestParam(defaultValue = "1") int pageNum,
            @Parameter(description = "每页大小") @RequestParam(defaultValue = "10") int pageSize,
            @Parameter(description = "案例类型") @RequestParam(required = false) String type,
            @Parameter(description = "状态筛选") @RequestParam(required = false) String status,
            @Parameter(description = "关键词搜索") @RequestParam(required = false) String keyword,
            HttpServletRequest request) {
        boolean admin = Roles.ADMIN.equals(request.getAttribute(AuthInterceptor.ROLE_ATTRIBUTE));
        return Result.success(scamCaseService.pageCases(pageNum, pageSize, type, status, keyword, admin));
    }

    /**
     * 根据 ID 获取案例详情
     *
     * @param id 案例 ID
     * @return 案例详情
     */
    @Operation(summary = "获取案例详情")
    @GetMapping("/{id}")
    public Result<ScamCase> getCaseById(
            @Parameter(description = "案例 ID", required = true) @PathVariable Long id,
            HttpServletRequest request) {
        ScamCase scamCase = scamCaseService.getCaseById(id);
        boolean admin = Roles.ADMIN.equals(request.getAttribute(AuthInterceptor.ROLE_ATTRIBUTE));
        if (!admin && scamCase != null && !ContentStatus.ACTIVE.getCode().equals(scamCase.getStatus())) {
            throw BusinessException.notFound("内容不存在");
        }
        return Result.success(scamCase);
    }

    /**
     * 添加诈骗案例
     *
     * @param scamCase 案例信息
     * @return 新增的案例
     */
    @Operation(summary = "添加诈骗案例")
    @RequireRole
    @PostMapping
    public Result<ScamCase> addCase(@RequestBody ScamCase scamCase) {
        return Result.success("添加成功", scamCaseService.addCase(scamCase));
    }

    /**
     * 更新诈骗案例
     *
     * @param id       案例 ID
     * @param scamCase 更新的案例信息
     * @return 更新后的案例
     */
    @Operation(summary = "更新诈骗案例")
    @RequireRole
    @PutMapping("/{id}")
    public Result<ScamCase> updateCase(
            @Parameter(description = "案例 ID", required = true) @PathVariable Long id,
            @RequestBody ScamCase scamCase) {
        return Result.success("更新成功", scamCaseService.updateCase(id, scamCase));
    }

    /**
     * 删除诈骗案例
     *
     * @param id 案例 ID
     * @return 操作结果
     */
    @Operation(summary = "删除诈骗案例")
    @RequireRole
    @DeleteMapping("/{id}")
    public Result<Void> deleteCase(
            @Parameter(description = "案例 ID", required = true) @PathVariable Long id) {
        scamCaseService.deleteCase(id);
        return Result.success("删除成功");
    }

    // ==================== 语义搜索（代理） ====================

    /**
     * 案例库语义搜索，复用知识库的统一检索链路
     *
     * @param query    搜索查询
     * @param topK     返回结果数量
     * @param caseType 可选的案例类型过滤
     * @return 语义搜索结果列表
     */
    @Operation(summary = "案例库语义搜索", description = "基于向量相似度的语义搜索，底层复用知识库统一检索链路")
    @GetMapping("/search/semantic")
    public Result<List<Map<String, Object>>> semanticSearch(
            @Parameter(description = "搜索查询", required = true) @RequestParam String query,
            @Parameter(description = "返回结果数量") @RequestParam(defaultValue = "5") int topK,
            @Parameter(description = "案例类型过滤") @RequestParam(required = false) String caseType) {
        return Result.success(knowledgeService.semanticSearch(query, topK, "scamcase", caseType));
    }

    // ==================== 向量化状态 ====================

    /**
     * 查询案例库向量化状态分布统计
     *
     * @return 各状态数量 Map（pending / processing / success / failed）
     */
    @Operation(summary = "查询案例向量化状态统计")
    @GetMapping("/vector-status")
    public Result<Map<String, Long>> getVectorStatusStats() {
        return Result.success(scamCaseService.getVectorStatusStats());
    }

    // ==================== 审核流程 ====================

    @Operation(summary = "提交案例审核", description = "普通用户新增/修改案例时调用，提交后状态为待审核")
    @PostMapping("/audit/submit")
    public Result<CaseAudit> submitAudit(
            @RequestParam(required = false) Long caseId,
            @RequestParam String title,
            @RequestParam String type,
            @RequestParam String content,
            @RequestParam(required = false) String tips,
            HttpServletRequest httpRequest) {
        if (title == null || title.isBlank()) {
            throw BusinessException.badRequest("标题不能为空");
        }
        if (title.length() > 100) {
            throw BusinessException.badRequest("标题长度不能超过 100 字符");
        }
        if (content == null || content.isBlank()) {
            throw BusinessException.badRequest("内容不能为空");
        }
        if (content.length() > 50000) {
            throw BusinessException.badRequest("内容长度不能超过 50000 字符");
        }
        Long userId = (Long) httpRequest.getAttribute(AuthInterceptor.USER_ID_ATTRIBUTE);
        return Result.success(scamCaseService.submitForAudit(caseId, title, type, content, tips, userId));
    }

    @Operation(summary = "获取待审核案例列表", description = "管理员查看待审核的案例")
    @RequireRole
    @GetMapping("/audit/pending")
    public Result<List<CaseAudit>> getPendingAudits() {
        return Result.success(scamCaseService.getPendingAudits());
    }

    @Operation(summary = "审核通过")
    @RequireRole
    @PostMapping("/audit/{auditId}/approve")
    public Result<CaseAudit> approveAudit(
            @Parameter(description = "审核记录 ID") @PathVariable Long auditId,
            @RequestParam(required = false) String comment,
            HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute(AuthInterceptor.USER_ID_ATTRIBUTE);
        return Result.success(scamCaseService.approveAudit(auditId, userId, comment));
    }

    @Operation(summary = "审核拒绝")
    @RequireRole
    @PostMapping("/audit/{auditId}/reject")
    public Result<CaseAudit> rejectAudit(
            @Parameter(description = "审核记录 ID") @PathVariable Long auditId,
            @RequestParam(required = false) String comment,
            HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute(AuthInterceptor.USER_ID_ATTRIBUTE);
        return Result.success(scamCaseService.rejectAudit(auditId, userId, comment));
    }
}
