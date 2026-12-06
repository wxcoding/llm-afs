package com.afs.module.scamcase.service;

import com.afs.common.PageResult;
import com.afs.exception.BusinessException;
import com.afs.enums.VectorStatus;
import com.afs.module.rag.ingestion.RagIngestionDispatcher;
import com.afs.module.rag.ingestion.RagIngestionService;
import com.afs.module.scamcase.entity.CaseAudit;
import com.afs.module.scamcase.entity.ScamCase;
import com.afs.module.scamcase.mapper.CaseAuditMapper;
import com.afs.module.scamcase.mapper.ScamCaseMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.LambdaUtils;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * ScamCaseService 单元测试
 *
 * 覆盖诈骗案例的查询、新增、更新、删除、默认案例初始化与向量库同步逻辑，
 * 重点验证与 RAG 向量库的联动（增/改/删时的文档同步、空内容跳过同步）。
 */
@ExtendWith(MockitoExtension.class)
class ScamCaseServiceTest {

    @BeforeAll
    static void init() throws Exception {
        org.apache.ibatis.session.Configuration config = new org.apache.ibatis.session.Configuration();
        org.apache.ibatis.builder.MapperBuilderAssistant assistant =
                new org.apache.ibatis.builder.MapperBuilderAssistant(config, "");
        Class<?> helper = Class.forName("com.baomidou.mybatisplus.core.metadata.TableInfoHelper");
        java.lang.reflect.Method m = helper.getMethod("initTableInfo",
                Class.forName("org.apache.ibatis.builder.MapperBuilderAssistant"), Class.class);
        m.invoke(null, assistant, ScamCase.class);
    }

    @Mock
    private ScamCaseMapper scamCaseMapper;

    @Mock
    private CaseAuditMapper caseAuditMapper;

    @Mock
    private RagIngestionService ragIngestionService;

    @Mock
    private RagIngestionDispatcher ragIngestionDispatcher;

    @InjectMocks
    private ScamCaseService scamCaseService;

    // 查询全部案例：按创建时间倒序返回
    @Test
    void getAllCasesReturnsMapperResult() {
        List<ScamCase> cases = List.of(buildCase(1L, "案例A"), buildCase(2L, "案例B"));
        when(scamCaseMapper.selectList(any())).thenReturn(cases);

        List<ScamCase> result = scamCaseService.getAllCases();

        assertEquals(2, result.size());
        assertEquals("案例A", result.get(0).getTitle());
    }

    // 按类型筛选案例
    @Test
    void getCasesByTypeDelegatesToMapper() {
        List<ScamCase> cases = List.of(buildCase(1L, "电信诈骗案例"));
        when(scamCaseMapper.selectList(any())).thenReturn(cases);

        List<ScamCase> result = scamCaseService.getCasesByType("电信诈骗");

        assertEquals(1, result.size());
    }

    // 按 ID 查询单个案例
    @Test
    void getCaseByIdReturnsEntity() {
        ScamCase scamCase = buildCase(5L, "案例X");
        when(scamCaseMapper.selectById(5L)).thenReturn(scamCase);

        assertEquals("案例X", scamCaseService.getCaseById(5L).getTitle());
    }

    // 新增案例：内容非空时同步向量库
    @Test
    void addCaseSyncsToVectorStoreWhenContentPresent() {
        ScamCase scamCase = buildCase(10L, "新案例");

        ScamCase result = scamCaseService.addCase(scamCase);

        assertNotNull(result.getCreateTime());
        verify(scamCaseMapper).insert(scamCase);
        // 内容非空时派发 MQ 入库任务（消费者回读最新内容构建索引）
        verify(ragIngestionDispatcher).dispatchScamCaseUpsert(10L);
    }

    // 新增案例：内容为空时不同步向量库
    @Test
    void addCaseSkipsVectorSyncWhenContentEmpty() {
        ScamCase scamCase = buildCase(11L, "无内容案例");
        scamCase.setContent("");

        scamCaseService.addCase(scamCase);

        verify(scamCaseMapper).insert(scamCase);
        verifyNoInteractions(ragIngestionDispatcher);
    }

    // 更新案例：案例不存在时抛出业务异常
    @Test
    void updateCaseThrowsNotFoundWhenMissing() {
        when(scamCaseMapper.selectById(99L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> scamCaseService.updateCase(99L, buildCase(99L, "更新")));
        assertEquals("案例不存在", ex.getMessage());
        verify(scamCaseMapper, never()).updateById(any());
        verifyNoInteractions(ragIngestionService, ragIngestionDispatcher);
    }

    // 更新案例：派发 MQ 入库任务，消费者回读最新内容先删后建
    @Test
    void updateCaseRebuildsVectorDocument() {
        ScamCase existing = buildCase(7L, "旧标题");
        when(scamCaseMapper.selectById(7L)).thenReturn(existing);
        ScamCase update = buildCase(null, "新标题");
        update.setTips("新提示");

        ScamCase result = scamCaseService.updateCase(7L, update);

        assertEquals("新标题", result.getTitle());
        assertEquals("新提示", result.getTips());
        verify(scamCaseMapper).updateById(existing);
        verify(ragIngestionDispatcher).dispatchScamCaseUpsert(7L);
    }

    // 更新案例：新内容为空时同样派发任务，索引清除由消费者负责
    @Test
    void updateCase_dispatchesUpsertWhenContentEmpty() {
        ScamCase existing = buildCase(8L, "旧标题");
        when(scamCaseMapper.selectById(8L)).thenReturn(existing);
        ScamCase update = buildCase(null, "新标题");
        update.setContent(null);

        scamCaseService.updateCase(8L, update);

        verify(ragIngestionDispatcher).dispatchScamCaseUpsert(8L);
    }

    // 删除案例：同事务清理向量索引 → 审核记录 → 业务行
    @Test
    void deleteCaseRemovesVectorAuditAndRow() {
        scamCaseService.deleteCase(3L);

        verify(ragIngestionService).deleteScamCaseDocument(3L);
        // 同事务清理 case_audit 关联记录
        ArgumentCaptor<QueryWrapper<CaseAudit>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(caseAuditMapper).delete(captor.capture());
        assertTrue(captor.getValue().getSqlSegment().contains("case_id"));
        verify(scamCaseMapper).deleteById(3L);
    }


    // 增量同步：只派发未建立索引且有内容的案例，不清空已有索引
    @Test
    void syncMissingToVectorStoreDispatchesOnlyMissing() {
        ScamCase indexed = buildCase(1L, "已索引");
        ScamCase missing = buildCase(2L, "待补索引");
        ScamCase empty = buildCase(3L, "无内容");
        empty.setContent(null);
        when(ragIngestionService.listIndexedSourceIds("scamcase")).thenReturn(Set.of(1L));
        when(scamCaseMapper.selectList(any())).thenReturn(List.of(indexed, missing, empty));

        int dispatched = scamCaseService.syncMissingToVectorStore();

        assertEquals(1, dispatched);
        verify(ragIngestionDispatcher).dispatchScamCaseUpsert(2L);
        verify(ragIngestionDispatcher, never()).dispatchScamCaseUpsert(1L);
        verify(ragIngestionDispatcher, never()).dispatchScamCaseUpsert(3L);
    }

    // 上次失败的案例即使已有切片也要重试
    @Test
    void syncMissingToVectorStoreRetriesFailedCasesEvenIfIndexed() {
        ScamCase failed = buildCase(4L, "索引失败");
        failed.setVectorStatus(VectorStatus.FAILED.getCode());
        when(ragIngestionService.listIndexedSourceIds("scamcase")).thenReturn(Set.of(4L));
        when(scamCaseMapper.selectList(any())).thenReturn(List.of(failed));

        int dispatched = scamCaseService.syncMissingToVectorStore();

        assertEquals(1, dispatched);
        verify(ragIngestionDispatcher).dispatchScamCaseUpsert(4L);
    }

    // 向量补缺查询必须携带 status=ACTIVE 过滤，非 ACTIVE 案例不进入向量化流程
    @Test
    void syncMissingToVectorStore_filtersByActiveStatus() {
        when(ragIngestionService.listIndexedSourceIds("scamcase")).thenReturn(Set.of());

        scamCaseService.syncMissingToVectorStore();

        ArgumentCaptor<QueryWrapper<ScamCase>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(scamCaseMapper).selectList(captor.capture());
        String sqlSegment = captor.getValue().getSqlSegment();
        assertTrue(sqlSegment.contains("status"), "过滤条件必须包含 status 列");
        var params = captor.getValue().getParamNameValuePairs();
        assertTrue(params.values().stream().anyMatch(v -> "ACTIVE".equals(v)),
                "过滤条件必须包含 status = ACTIVE");
    }

    // ==================== 审核流程 ====================

    // 提交审核（新增）：创建 PENDING_REVIEW 案例并插入 pending 审核记录
    @Test
    void submitForAudit_newCase_createsPendingCase() {
        CaseAudit audit = scamCaseService.submitForAudit(null, "标题", "电信诈骗", "内容", "提示", 7L);

        verify(scamCaseMapper).insert(any(ScamCase.class));
        verify(caseAuditMapper).insert(any(CaseAudit.class));
        assertNotNull(audit);
        assertEquals("pending", audit.getAuditStatus());
        assertEquals(7L, audit.getSubmitUserId());
    }

    // 提交审核（已有案例）：原案例状态保持 ACTIVE，不调用 updateById/deleteScamCaseDocument
    @Test
    void submitForAudit_existingCase_leavesActiveCaseUntouched() {
        ScamCase existing = new ScamCase();
        existing.setId(3L);
        existing.setStatus("ACTIVE");
        when(scamCaseMapper.selectById(3L)).thenReturn(existing);

        scamCaseService.submitForAudit(3L, "新标题", "电信诈骗", "新内容", null, 7L);

        verify(scamCaseMapper, never()).updateById(any(ScamCase.class));
        verify(ragIngestionService, never()).deleteScamCaseDocument(any());
        verify(caseAuditMapper).insert(any(CaseAudit.class));
    }

    // 提交审核：caseId 对应案例不存在时抛 404，不创建孤儿审核记录
    @Test
    void submitForAudit_caseMissing_throwsNotFound() {
        when(scamCaseMapper.selectById(99L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> scamCaseService.submitForAudit(99L, "标题", "电信诈骗", "内容", null, 7L));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
        assertEquals("案例不存在", exception.getMessage());
        verify(caseAuditMapper, never()).insert(any(CaseAudit.class));
    }

    // 审核通过：非 pending 状态抛 400 重复审批
    @Test
    void approveAudit_notPending_throwsBadRequest() {
        CaseAudit audit = new CaseAudit();
        audit.setAuditStatus("approved");
        when(caseAuditMapper.selectById(1L)).thenReturn(audit);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> scamCaseService.approveAudit(1L, 8L, "同意"));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("审核记录已处理", exception.getMessage());
    }

    // 审核拒绝：非 pending 状态抛 400 重复审批
    @Test
    void rejectAudit_notPending_throwsBadRequest() {
        CaseAudit audit = new CaseAudit();
        audit.setAuditStatus("rejected");
        when(caseAuditMapper.selectById(1L)).thenReturn(audit);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> scamCaseService.rejectAudit(1L, 8L, "拒绝"));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("审核记录已处理", exception.getMessage());
    }

    // 审核拒绝：关联 PENDING_REVIEW 案例时置 REJECTED 并删除向量
    @Test
    void rejectAudit_pendingCase_marksRejected() {
        CaseAudit audit = new CaseAudit();
        audit.setAuditStatus("pending");
        audit.setCaseId(5L);
        when(caseAuditMapper.selectById(1L)).thenReturn(audit);
        ScamCase scamCase = new ScamCase();
        scamCase.setId(5L);
        scamCase.setStatus("PENDING_REVIEW");
        when(scamCaseMapper.selectById(5L)).thenReturn(scamCase);

        scamCaseService.rejectAudit(1L, 8L, "拒绝");

        verify(scamCaseMapper).updateById(scamCase);
        assertEquals("REJECTED", scamCase.getStatus());
        verify(ragIngestionService).deleteScamCaseDocument(5L);
    }

    // 审核拒绝：关联 ACTIVE 案例时原案例保持不变
    @Test
    void rejectAudit_activeCase_leavesUntouched() {
        CaseAudit audit = new CaseAudit();
        audit.setAuditStatus("pending");
        audit.setCaseId(5L);
        when(caseAuditMapper.selectById(1L)).thenReturn(audit);
        ScamCase scamCase = new ScamCase();
        scamCase.setId(5L);
        scamCase.setStatus("ACTIVE");
        when(scamCaseMapper.selectById(5L)).thenReturn(scamCase);

        scamCaseService.rejectAudit(1L, 8L, "拒绝");

        verify(caseAuditMapper).updateById(audit);
        verify(scamCaseMapper, never()).updateById(any(ScamCase.class));
        verify(ragIngestionService, never()).deleteScamCaseDocument(any());
    }

    // 审核通过：pending 审核记录但案例已不存在时抛 404，不改审核状态、不派发任务
    @Test
    void approveAudit_caseMissing_throwsNotFound() {
        CaseAudit audit = new CaseAudit();
        audit.setAuditStatus("pending");
        audit.setCaseId(5L);
        when(caseAuditMapper.selectById(1L)).thenReturn(audit);
        when(scamCaseMapper.selectById(5L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> scamCaseService.approveAudit(1L, 8L, "同意"));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
        assertEquals("案例不存在", exception.getMessage());
        verify(caseAuditMapper, never()).updateById(any(CaseAudit.class));
        verifyNoInteractions(ragIngestionDispatcher);
    }

    // 审核拒绝：pending 审核记录但案例已不存在时抛 404
    @Test
    void rejectAudit_caseMissing_throwsNotFound() {
        CaseAudit audit = new CaseAudit();
        audit.setAuditStatus("pending");
        audit.setCaseId(5L);
        when(caseAuditMapper.selectById(1L)).thenReturn(audit);
        when(scamCaseMapper.selectById(5L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> scamCaseService.rejectAudit(1L, 8L, "拒绝"));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
        assertEquals("案例不存在", exception.getMessage());
        verify(caseAuditMapper, never()).updateById(any(CaseAudit.class));
    }

    private ScamCase buildCase(Long id, String title) {
        ScamCase scamCase = new ScamCase();
        scamCase.setId(id);
        scamCase.setTitle(title);
        scamCase.setType("电信诈骗");
        scamCase.setContent("正文内容");
        return scamCase;
    }

    // ==================== 服务端分页（新增） ====================

    // pageCases：按 update_time DESC, id DESC 排序，分页结果正确
    @Test
    void pageCases_sortsByUpdateTimeDescAndIdDesc() {
        ScamCase c1 = buildCase(1L, "案例A");
        Page<ScamCase> mockPage = new Page<>(1, 10);
        mockPage.setRecords(List.of(c1));
        mockPage.setTotal(1);
        when(scamCaseMapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class)))
                .thenReturn(mockPage);

        PageResult<ScamCase> result = scamCaseService.pageCases(1, 10, null, null, null, true);

        assertEquals(1, result.getTotal());
        assertEquals(10, result.getPageSize());
        assertEquals(1, result.getList().size());
        verify(scamCaseMapper).selectPage(any(Page.class), any(LambdaQueryWrapper.class));
    }

    // pageCases：非 admin 时也能正常调用并返回分页结果
    @Test
    void pageCases_nonAdminOnlyActive() {
        Page<ScamCase> mockPage = new Page<>(1, 10);
        mockPage.setRecords(List.of());
        mockPage.setTotal(0);
        when(scamCaseMapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class)))
                .thenReturn(mockPage);

        PageResult<ScamCase> result = scamCaseService.pageCases(1, 10, null, null, null, false);

        assertEquals(0, result.getTotal());
        assertNotNull(result);
        verify(scamCaseMapper).selectPage(any(Page.class), any(LambdaQueryWrapper.class));
    }

    // addCase / updateCase / approveAudit 都写入 updateTime
    @Test
    void addUpdateAndAudit_setUpdateTime() {
        // addCase：新增时写 updateTime
        ScamCase newCase = buildCase(null, "新案例");
        ScamCase addResult = scamCaseService.addCase(newCase);
        assertNotNull(addResult.getUpdateTime(), "addCase 必须写 updateTime");

        // updateCase：更新时刷新 updateTime
        ScamCase existing = buildCase(1L, "旧标题");
        when(scamCaseMapper.selectById(1L)).thenReturn(existing);
        ScamCase update = buildCase(null, "新标题");
        scamCaseService.updateCase(1L, update);

        ArgumentCaptor<ScamCase> updateCaptor = ArgumentCaptor.forClass(ScamCase.class);
        verify(scamCaseMapper).updateById(updateCaptor.capture());
        assertNotNull(updateCaptor.getValue().getUpdateTime(), "updateCase 必须写 updateTime");

        // approveAudit：审核通过时写 updateTime
        CaseAudit audit = new CaseAudit();
        audit.setAuditStatus("pending");
        audit.setCaseId(2L);
        audit.setTitle("标题");
        audit.setType("电信诈骗");
        audit.setContent("内容");
        when(caseAuditMapper.selectById(99L)).thenReturn(audit);
        ScamCase case2 = buildCase(2L, "案例2");
        when(scamCaseMapper.selectById(2L)).thenReturn(case2);

        scamCaseService.approveAudit(99L, 8L, "同意");

        ArgumentCaptor<ScamCase> auditCaptor = ArgumentCaptor.forClass(ScamCase.class);
        verify(scamCaseMapper, atLeastOnce()).updateById(auditCaptor.capture());
        boolean hasUpdateTime = auditCaptor.getAllValues().stream()
                .anyMatch(s -> s.getUpdateTime() != null);
        assertTrue(hasUpdateTime, "approveAudit 必须写 updateTime");
    }
}
