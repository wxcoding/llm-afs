package com.afs.module.knowledge.controller;

import com.afs.common.PageResult;
import com.afs.common.constant.Roles;
import com.afs.enums.KnowledgeStatus;
import com.afs.exception.BusinessException;
import com.afs.exception.GlobalExceptionHandler;
import com.afs.module.knowledge.entity.Knowledge;
import com.afs.module.knowledge.entity.KnowledgeAudit;
import com.afs.module.knowledge.service.KnowledgeService;
import com.afs.module.knowledge.vo.BatchUploadResultVO;
import com.afs.module.scamcase.service.ScamCaseService;
import com.afs.security.AuthInterceptor;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * KnowledgeController 单元测试
 *
 * 基于 MockMvc standaloneSetup（不启动 Spring 容器），mock KnowledgeService，
 * 覆盖全部端点的正常路径：基础 CRUD、语义搜索、向量同步、单文件/批量上传
 * （含全部成功/部分成功/全部失败三种消息分支）、支持类型查询、
 * 审核提交/待审核列表/通过/拒绝；
 * 异常路径：standalone 模式未注册全局异常处理器，业务异常向外抛出。
 */
class KnowledgeControllerTest {

    private KnowledgeService knowledgeService;
    private ScamCaseService scamCaseService;
    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        knowledgeService = mock(KnowledgeService.class);
        scamCaseService = mock(ScamCaseService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new KnowledgeController(knowledgeService, scamCaseService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    // ==================== 基础 CRUD ====================

    private Knowledge buildActiveKnowledge(String title) {
        Knowledge k = new Knowledge();
        k.setTitle(title);
        k.setStatus(KnowledgeStatus.ACTIVE.getCode());
        return k;
    }

    // 无筛选参数时查询全部知识（MockMvc 默认普通用户，仅返回 ACTIVE）
    @Test
    void getKnowledge_noParams_callsGetAll() throws Exception {
        when(knowledgeService.getAllKnowledge()).thenReturn(List.of(buildActiveKnowledge("防骗指南")));

        mockMvc.perform(get("/api/knowledge"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].title").value("防骗指南"));
        verify(knowledgeService).getAllKnowledge();
    }

    // 管理员可看到全部状态
    @Test
    void getKnowledge_adminReturnsAllStatuses() throws Exception {
        Knowledge pending = new Knowledge();
        pending.setTitle("待审核");
        pending.setStatus(KnowledgeStatus.PENDING_REVIEW.getCode());
        when(knowledgeService.getAllKnowledge()).thenReturn(List.of(buildActiveKnowledge("已发布"), pending));

        mockMvc.perform(get("/api/knowledge").requestAttr(AuthInterceptor.ROLE_ATTRIBUTE, Roles.ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));
    }

    // 普通用户看不到非 ACTIVE 知识
    @Test
    void getKnowledge_hidesNonActiveFromNormalUser() throws Exception {
        Knowledge pending = new Knowledge();
        pending.setTitle("待审核");
        pending.setStatus(KnowledgeStatus.PENDING_REVIEW.getCode());
        when(knowledgeService.getAllKnowledge()).thenReturn(List.of(buildActiveKnowledge("已发布"), pending));

        mockMvc.perform(get("/api/knowledge"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].title").value("已发布"));
    }

    // 带分类参数时按分类查询
    @Test
    void getKnowledge_withCategory_callsGetByCategory() throws Exception {
        when(knowledgeService.getKnowledgeByCategory("诈骗类型")).thenReturn(List.of(buildActiveKnowledge("标题")));

        mockMvc.perform(get("/api/knowledge").param("category", "诈骗类型"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(knowledgeService).getKnowledgeByCategory("诈骗类型");
    }

    // 带关键词参数时走关键词搜索（关键词优先于分类）
    @Test
    void getKnowledge_withKeyword_callsSearch() throws Exception {
        when(knowledgeService.searchKnowledge("刷单")).thenReturn(List.of(buildActiveKnowledge("标题")));

        mockMvc.perform(get("/api/knowledge").param("keyword", "刷单").param("category", "诈骗类型"))
                .andExpect(status().isOk());
        verify(knowledgeService).searchKnowledge("刷单");
    }

    // 按 ID 查询知识（普通用户看不到非 ACTIVE）
    @Test
    void getKnowledgeById_returnsKnowledge() throws Exception {
        when(knowledgeService.getKnowledgeById(1L)).thenReturn(buildActiveKnowledge("标题"));

        mockMvc.perform(get("/api/knowledge/{id}", 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("标题"));
    }

    // 普通用户请求非 ACTIVE 知识时返回 404
    @Test
    void getKnowledgeById_nonActiveReturns404ForNormalUser() throws Exception {
        Knowledge pending = new Knowledge();
        pending.setStatus(KnowledgeStatus.PENDING_REVIEW.getCode());
        when(knowledgeService.getKnowledgeById(9L)).thenReturn(pending);

        mockMvc.perform(get("/api/knowledge/{id}", 9L))
                .andExpect(status().isNotFound());
    }

    // service 抛出业务异常时，经过全局异常处理器转为 HTTP 响应
    @Test
    void getKnowledgeById_serviceThrows_returns404() throws Exception {
        when(knowledgeService.getKnowledgeById(9L)).thenThrow(BusinessException.notFound("知识不存在"));

        mockMvc.perform(get("/api/knowledge/{id}", 9L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("知识不存在"));
    }

    // 新增知识：请求体字段映射到实体并调用 service
    @Test
    void addKnowledge_mapsBodyAndCallsService() throws Exception {
        Knowledge saved = new Knowledge();
        saved.setTitle("标题");
        when(knowledgeService.addKnowledge(any(Knowledge.class))).thenReturn(saved);

        mockMvc.perform(post("/api/knowledge")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "标题", "category", "分类", "content", "内容"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("添加成功"))
                .andExpect(jsonPath("$.data.title").value("标题"));
        verify(knowledgeService).addKnowledge(any(Knowledge.class));
    }

    // 更新知识
    @Test
    void updateKnowledge_callsService() throws Exception {
        when(knowledgeService.updateKnowledge(eq(1L), any(Knowledge.class))).thenReturn(new Knowledge());

        mockMvc.perform(put("/api/knowledge/{id}", 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("title", "新标题"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("更新成功"));
        verify(knowledgeService).updateKnowledge(eq(1L), any(Knowledge.class));
    }

    // 删除知识
    @Test
    void deleteKnowledge_callsService() throws Exception {
        mockMvc.perform(delete("/api/knowledge/{id}", 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("删除成功"));
        verify(knowledgeService).deleteKnowledge(1L);
    }

    // ==================== 搜索与向量同步 ====================

    // 语义搜索：默认限定知识库，透传 query/topK/sourceType
    @Test
    void semanticSearch_passesQueryAndTopK() throws Exception {
        when(knowledgeService.semanticSearch("诈骗", 3, "knowledge", null))
                .thenReturn(List.of(Map.of("id", 1L, "score", 0.9)));

        mockMvc.perform(get("/api/knowledge/search/semantic")
                        .param("query", "诈骗").param("topK", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(1));
        verify(knowledgeService).semanticSearch("诈骗", 3, "knowledge", null);
    }

    // 语义搜索：sourceType=scamcase 且带 caseType 时原样透传
    @Test
    void semanticSearch_scamcaseWithCaseType_passesThrough() throws Exception {
        when(knowledgeService.semanticSearch("刷单", 5, "scamcase", "电信诈骗"))
                .thenReturn(List.of(Map.of("id", 7L, "type", "scamcase")));

        mockMvc.perform(get("/api/knowledge/search/semantic")
                        .param("query", "刷单")
                        .param("topK", "5")
                        .param("sourceType", "scamcase")
                        .param("caseType", "电信诈骗"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(7));
        verify(knowledgeService).semanticSearch("刷单", 5, "scamcase", "电信诈骗");
    }

    // 补齐向量索引：分别派发知识库与案例库的缺失索引
    @Test
    void syncVectorStore_dispatchesMissingForBothSources() throws Exception {
        when(knowledgeService.syncPendingToVectorStore()).thenReturn(2);
        when(scamCaseService.syncMissingToVectorStore()).thenReturn(3);

        mockMvc.perform(post("/api/knowledge/sync-vector"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.knowledge").value(2))
                .andExpect(jsonPath("$.data.scamcase").value(3));
        verify(knowledgeService).syncPendingToVectorStore();
        verify(scamCaseService).syncMissingToVectorStore();
    }

    // ==================== 文档上传 ====================

    // 单文件上传
    @Test
    void uploadDocument_callsServiceWithParams() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "a.txt", "text/plain", "内容".getBytes());
        Knowledge saved = new Knowledge();
        saved.setTitle("标题");
        when(knowledgeService.uploadDocument(any(MultipartFile.class), eq("分类"), eq("标题")))
                .thenReturn(saved);

        mockMvc.perform(multipart("/api/knowledge/upload").file(file)
                        .param("category", "分类").param("title", "标题"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("文档上传成功"))
                .andExpect(jsonPath("$.data.title").value("标题"));
    }

    // 批量上传：全部成功时的消息
    @Test
    void uploadBatch_allSuccess_message() throws Exception {
        MockMultipartFile file = new MockMultipartFile("files", "a.txt", "text/plain", "x".getBytes());
        when(knowledgeService.uploadDocumentsBatch(any(MultipartFile[].class), isNull()))
                .thenReturn(new BatchUploadResultVO(2, 0, ""));

        mockMvc.perform(multipart("/api/knowledge/upload/batch").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("全部上传成功"))
                .andExpect(jsonPath("$.data.successCount").value(2));
    }

    // 批量上传：部分成功时的消息
    @Test
    void uploadBatch_partialFailure_message() throws Exception {
        MockMultipartFile file = new MockMultipartFile("files", "a.txt", "text/plain", "x".getBytes());
        when(knowledgeService.uploadDocumentsBatch(any(MultipartFile[].class), isNull()))
                .thenReturn(new BatchUploadResultVO(1, 1, "b.exe: 不支持的文件格式"));

        mockMvc.perform(multipart("/api/knowledge/upload/batch").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("部分上传成功"))
                .andExpect(jsonPath("$.data.failCount").value(1));
    }

    // 批量上传：全部失败时的消息
    @Test
    void uploadBatch_allFail_message() throws Exception {
        MockMultipartFile file = new MockMultipartFile("files", "a.exe", "text/plain", "x".getBytes());
        when(knowledgeService.uploadDocumentsBatch(any(MultipartFile[].class), isNull()))
                .thenReturn(new BatchUploadResultVO(0, 1, "a.exe: 不支持的文件格式"));

        mockMvc.perform(multipart("/api/knowledge/upload/batch").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("全部上传失败"));
    }

    // 查询支持的文件类型列表
    @Test
    void getSupportedTypes_returnsTypeList() throws Exception {
        mockMvc.perform(get("/api/knowledge/supported-types"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.maxFileSizeMB").value(10))
                .andExpect(jsonPath("$.data.types.length()").value(8))
                .andExpect(jsonPath("$.data.types[0].extension").value(".pdf"));
    }

    // ==================== 审核流程 ====================

    // 提交审核：请求体即使带 submitUserId 也会被忽略，以登录态为准
    @Test
    void submitForAudit_usesSessionUserId() throws Exception {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("pending");
        when(knowledgeService.submitForAudit(eq(1L), eq("标题"), eq("内容"), eq("分类"), eq(7L)))
                .thenReturn(audit);

        mockMvc.perform(post("/api/knowledge/audit/submit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "knowledgeId", 1, "title", "标题", "content", "内容",
                                "category", "分类", "submitUserId", 999)))
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 7L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.auditStatus").value("pending"));
        verify(knowledgeService).submitForAudit(1L, "标题", "内容", "分类", 7L);
    }

    // 查询待审核列表
    @Test
    void getPendingAudits_returnsList() throws Exception {
        when(knowledgeService.getPendingAudits()).thenReturn(List.of(new KnowledgeAudit()));

        mockMvc.perform(get("/api/knowledge/audit/pending"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
    }

    // 审核通过：从请求属性取 userId，不从参数
    @Test
    void approveAudit_callsService() throws Exception {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("approved");
        when(knowledgeService.approveAudit(1L, 8L, "同意")).thenReturn(audit);

        mockMvc.perform(post("/api/knowledge/audit/{auditId}/approve", 1L)
                        .param("comment", "同意")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 8L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.auditStatus").value("approved"));
        verify(knowledgeService).approveAudit(1L, 8L, "同意");
    }

    // 审核拒绝
    @Test
    void rejectAudit_callsService() throws Exception {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("rejected");
        when(knowledgeService.rejectAudit(1L, 8L, "内容不准确")).thenReturn(audit);

        mockMvc.perform(post("/api/knowledge/audit/{auditId}/reject", 1L)
                        .param("comment", "内容不准确")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 8L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.auditStatus").value("rejected"));
        verify(knowledgeService).rejectAudit(1L, 8L, "内容不准确");
    }

    // ==================== 服务端分页（新增） ====================

    // /page 接口：参数透传、返回结构正确、非 admin 越权过滤由 service 层处理
    @Test
    void page_returnsPageResultAndFilters() throws Exception {
        PageResult<Knowledge> pageResult = new PageResult<>(
                List.of(buildActiveKnowledge("防骗指南"), buildActiveKnowledge("电信诈骗")),
                2L, 1, 10);
        when(knowledgeService.pageKnowledge(1, 10, "诈骗", "ACTIVE", null, true))
                .thenReturn(pageResult);

        mockMvc.perform(get("/api/knowledge/page")
                        .param("pageNum", "1")
                        .param("pageSize", "10")
                        .param("category", "诈骗")
                        .param("status", "ACTIVE")
                        .requestAttr(AuthInterceptor.ROLE_ATTRIBUTE, Roles.ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.list.length()").value(2))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.pageNum").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(10));
        verify(knowledgeService).pageKnowledge(1, 10, "诈骗", "ACTIVE", null, true);
    }

    // /page 接口：普通用户请求时 admin=false
    @Test
    void page_nonAdminPassesAdminFalse() throws Exception {
        PageResult<Knowledge> emptyPage = new PageResult<>(List.of(), 0L, 1, 10);
        when(knowledgeService.pageKnowledge(1, 10, null, null, null, false))
                .thenReturn(emptyPage);

        mockMvc.perform(get("/api/knowledge/page"))
                .andExpect(status().isOk());
        verify(knowledgeService).pageKnowledge(1, 10, null, null, null, false);
    }
}
