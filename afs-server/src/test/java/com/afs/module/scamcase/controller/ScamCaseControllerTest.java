package com.afs.module.scamcase.controller;

import com.afs.common.PageResult;
import com.afs.common.constant.Roles;
import com.afs.exception.BusinessException;
import com.afs.exception.GlobalExceptionHandler;
import com.afs.module.knowledge.service.KnowledgeService;
import com.afs.module.scamcase.entity.CaseAudit;
import com.afs.module.scamcase.entity.ScamCase;
import com.afs.module.scamcase.service.ScamCaseService;
import com.afs.security.AuthInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ScamCaseController 单元测试
 *
 * 基于 MockMvc standalone 模式验证诈骗案例 REST 接口的正常路径，
 * 以及案例不存在时的业务异常（404）响应。
 */
class ScamCaseControllerTest {

    private MockMvc mockMvc;

    private ScamCaseService scamCaseService;

    private KnowledgeService knowledgeService;

    @BeforeEach
    void setUp() {
        scamCaseService = mock(ScamCaseService.class);
        knowledgeService = mock(KnowledgeService.class);
        // 注册全局异常处理器以覆盖业务异常分支
        mockMvc = MockMvcBuilders.standaloneSetup(new ScamCaseController(scamCaseService, knowledgeService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    // 不传 type 时返回全部案例
    @Test
    void getCasesWithoutTypeReturnsAll() throws Exception {
        when(scamCaseService.getAllCases()).thenReturn(List.of(buildCase(1L, "案例A")));

        mockMvc.perform(get("/api/cases"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].title").value("案例A"));
        verify(scamCaseService).getAllCases();
        verify(scamCaseService, never()).getCasesByType(any());
    }

    // 传入 type 时按类型筛选
    @Test
    void getCasesWithTypeFiltersByType() throws Exception {
        when(scamCaseService.getCasesByType("电信诈骗")).thenReturn(List.of(buildCase(2L, "案例B")));

        mockMvc.perform(get("/api/cases").param("type", "电信诈骗"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].title").value("案例B"));
        verify(scamCaseService).getCasesByType("电信诈骗");
    }

    // 传入空字符串 type 时视为未筛选
    @Test
    void getCasesWithBlankTypeReturnsAll() throws Exception {
        when(scamCaseService.getAllCases()).thenReturn(List.of());

        mockMvc.perform(get("/api/cases").param("type", ""))
                .andExpect(status().isOk());
        verify(scamCaseService).getAllCases();
    }

    // 按 ID 查询案例详情（普通用户看不到非 ACTIVE）
    @Test
    void getCaseByIdReturnsCase() throws Exception {
        when(scamCaseService.getCaseById(1L)).thenReturn(buildCase(1L, "案例A"));

        mockMvc.perform(get("/api/cases/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(1))
                .andExpect(jsonPath("$.data.title").value("案例A"));
    }

    // 普通用户请求非 ACTIVE 案例时返回 404
    @Test
    void getCaseById_nonActiveForNormalUserReturns404() throws Exception {
        ScamCase pending = buildCase(3L, "待审核");
        pending.setStatus("PENDING_REVIEW");
        when(scamCaseService.getCaseById(3L)).thenReturn(pending);

        mockMvc.perform(get("/api/cases/3"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));
    }

    // 管理员可看到非 ACTIVE 案例
    @Test
    void getCaseById_adminCanSeeNonActive() throws Exception {
        ScamCase pending = buildCase(3L, "待审核");
        pending.setStatus("PENDING_REVIEW");
        when(scamCaseService.getCaseById(3L)).thenReturn(pending);

        mockMvc.perform(get("/api/cases/3").requestAttr(AuthInterceptor.ROLE_ATTRIBUTE, Roles.ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("待审核"));
    }

    // 新增案例成功
    @Test
    void addCaseReturnsSuccessMessage() throws Exception {
        when(scamCaseService.addCase(any(ScamCase.class))).thenReturn(buildCase(1L, "新案例"));

        mockMvc.perform(post("/api/cases")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"新案例\",\"type\":\"电信诈骗\",\"content\":\"正文\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("添加成功"))
                .andExpect(jsonPath("$.data.title").value("新案例"));
    }

    // 更新案例成功
    @Test
    void updateCaseReturnsSuccessMessage() throws Exception {
        when(scamCaseService.updateCase(eq(1L), any(ScamCase.class))).thenReturn(buildCase(1L, "更新后"));

        mockMvc.perform(put("/api/cases/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"更新后\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("更新成功"))
                .andExpect(jsonPath("$.data.title").value("更新后"));
    }

    // 更新不存在的案例时返回 404 业务错误
    @Test
    void updateCaseReturns404WhenCaseMissing() throws Exception {
        when(scamCaseService.updateCase(eq(99L), any(ScamCase.class)))
                .thenThrow(BusinessException.notFound("案例不存在"));

        mockMvc.perform(put("/api/cases/99")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"更新\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("案例不存在"));
    }

    // 删除案例成功
    @Test
    void deleteCaseReturnsSuccessMessage() throws Exception {
        mockMvc.perform(delete("/api/cases/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("删除成功"));
        verify(scamCaseService).deleteCase(1L);
    }

    // 普通用户只能看到已发布案例，待审核内容不进入列表
    @Test
    void getCasesHidesNonActiveFromNormalUser() throws Exception {
        ScamCase pending = buildCase(3L, "待审核案例");
        pending.setStatus("PENDING_REVIEW");
        when(scamCaseService.getAllCases()).thenReturn(List.of(buildCase(1L, "案例A"), pending));

        mockMvc.perform(get("/api/cases"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].title").value("案例A"));
    }

    // 管理员可以看到全部状态，便于管理待审核/已拒绝案例
    @Test
    void getCasesReturnsAllForAdmin() throws Exception {
        ScamCase pending = buildCase(3L, "待审核案例");
        pending.setStatus("PENDING_REVIEW");
        when(scamCaseService.getAllCases()).thenReturn(List.of(buildCase(1L, "案例A"), pending));

        mockMvc.perform(get("/api/cases").requestAttr(AuthInterceptor.ROLE_ATTRIBUTE, Roles.ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));
    }

    // ==================== 审核流程 ====================

    // 提交案例审核：submitUserId 从登录态取，不从参数
    @Test
    void submitAudit_usesSessionUserId() throws Exception {
        CaseAudit audit = new CaseAudit();
        audit.setAuditStatus("pending");
        when(scamCaseService.submitForAudit(eq(null), eq("标题"), eq("电信诈骗"),
                eq("内容"), eq("提示"), eq(7L))).thenReturn(audit);

        mockMvc.perform(post("/api/cases/audit/submit")
                        .param("title", "标题")
                        .param("type", "电信诈骗")
                        .param("content", "内容")
                        .param("tips", "提示")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 7L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.auditStatus").value("pending"));
        verify(scamCaseService).submitForAudit(null, "标题", "电信诈骗", "内容", "提示", 7L);
    }

    // 审核通过：userId 从登录态取
    @Test
    void approveAudit_usesSessionUserId() throws Exception {
        CaseAudit audit = new CaseAudit();
        audit.setAuditStatus("approved");
        when(scamCaseService.approveAudit(1L, 8L, "同意")).thenReturn(audit);

        mockMvc.perform(post("/api/cases/audit/{auditId}/approve", 1L)
                        .param("comment", "同意")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 8L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.auditStatus").value("approved"));
        verify(scamCaseService).approveAudit(1L, 8L, "同意");
    }

    // 审核拒绝：userId 从登录态取
    @Test
    void rejectAudit_usesSessionUserId() throws Exception {
        CaseAudit audit = new CaseAudit();
        audit.setAuditStatus("rejected");
        when(scamCaseService.rejectAudit(1L, 8L, "内容不准确")).thenReturn(audit);

        mockMvc.perform(post("/api/cases/audit/{auditId}/reject", 1L)
                        .param("comment", "内容不准确")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 8L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.auditStatus").value("rejected"));
        verify(scamCaseService).rejectAudit(1L, 8L, "内容不准确");
    }

    // ==================== 服务端分页（新增） ====================

    // /page 接口：参数透传、返回结构正确
    @Test
    void page_returnsPageResultAndFilters() throws Exception {
        PageResult<ScamCase> pageResult = new PageResult<>(
                List.of(buildCase(1L, "案例A"), buildCase(2L, "案例B")),
                2L, 1, 10);
        when(scamCaseService.pageCases(1, 10, "电信诈骗", "ACTIVE", null, true))
                .thenReturn(pageResult);

        mockMvc.perform(get("/api/cases/page")
                        .param("pageNum", "1")
                        .param("pageSize", "10")
                        .param("type", "电信诈骗")
                        .param("status", "ACTIVE")
                        .requestAttr(AuthInterceptor.ROLE_ATTRIBUTE, Roles.ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.list.length()").value(2))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.pageNum").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(10));
        verify(scamCaseService).pageCases(1, 10, "电信诈骗", "ACTIVE", null, true);
    }

    // /page 接口：普通用户请求时 admin=false
    @Test
    void page_nonAdminPassesAdminFalse() throws Exception {
        PageResult<ScamCase> emptyPage = new PageResult<>(List.of(), 0L, 1, 10);
        when(scamCaseService.pageCases(1, 10, null, null, null, false))
                .thenReturn(emptyPage);

        mockMvc.perform(get("/api/cases/page"))
                .andExpect(status().isOk());
        verify(scamCaseService).pageCases(1, 10, null, null, null, false);
    }

    private ScamCase buildCase(Long id, String title) {
        ScamCase scamCase = new ScamCase();
        scamCase.setId(id);
        scamCase.setTitle(title);
        scamCase.setType("电信诈骗");
        scamCase.setStatus("ACTIVE");
        return scamCase;
    }
}
