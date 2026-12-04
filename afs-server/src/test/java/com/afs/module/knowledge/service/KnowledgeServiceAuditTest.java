package com.afs.module.knowledge.service;

import com.afs.enums.KnowledgeStatus;
import com.afs.exception.BusinessException;
import com.afs.module.knowledge.entity.Knowledge;
import com.afs.module.knowledge.entity.KnowledgeAudit;
import com.afs.module.knowledge.mapper.KnowledgeAuditMapper;
import com.afs.module.knowledge.mapper.KnowledgeMapper;
import com.afs.module.rag.ingestion.RagIngestionDispatcher;
import com.afs.module.rag.ingestion.RagIngestionService;
import com.afs.module.rag.search.RagSearchService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * KnowledgeService 审核流程单元测试
 *
 * 覆盖：提交审核（新增/修改/知识不存在三分支）、待审核列表、
 * 审核通过（记录不存在、关联已有知识、新增知识、派发失败静默四分枝）、
 * 审核拒绝（记录不存在、知识置 REJECTED、知识缺失三分支）。
 */
@ExtendWith(MockitoExtension.class)
class KnowledgeServiceAuditTest {

    @Mock
    private KnowledgeMapper knowledgeMapper;
    @Mock
    private KnowledgeAuditMapper auditMapper;
    @Mock
    private RagIngestionService ragIngestionService;
    @Mock
    private RagIngestionDispatcher ragIngestionDispatcher;
    @Mock
    private RagSearchService ragSearchService;

    @InjectMocks
    private KnowledgeService knowledgeService;

    // ==================== 审核流程 ====================

    // 提交审核（新增）：创建 PENDING_REVIEW 知识并插入 pending 审核记录
    @Test
    void submitForAudit_newKnowledge_insertsPendingKnowledgeAndAudit() {
        KnowledgeAudit audit = knowledgeService.submitForAudit(null, "标题", "内容", "分类", 7L);

        // 新增知识，状态为待审核
        ArgumentCaptor<Knowledge> knowledgeCaptor = ArgumentCaptor.forClass(Knowledge.class);
        verify(knowledgeMapper).insert(knowledgeCaptor.capture());
        assertEquals(KnowledgeStatus.PENDING_REVIEW.getCode(), knowledgeCaptor.getValue().getStatus());

        // 审核记录状态为 pending
        ArgumentCaptor<KnowledgeAudit> auditCaptor = ArgumentCaptor.forClass(KnowledgeAudit.class);
        verify(auditMapper).insert(auditCaptor.capture());
        KnowledgeAudit inserted = auditCaptor.getValue();
        assertEquals("pending", inserted.getAuditStatus());
        assertEquals("标题", inserted.getTitle());
        assertEquals(7L, inserted.getSubmitUserId());
        assertNotNull(inserted.getSubmitTime());
        assertSame(inserted, audit);
    }

    // 提交审核（修改已有知识）：原知识状态保持不变，不调用 updateById/deleteKnowledgeDocument
    @Test
    void submitForAudit_existingKnowledge_leavesActiveUntouched() {
        Knowledge existing = new Knowledge();
        existing.setId(3L);
        existing.setStatus(KnowledgeStatus.ACTIVE.getCode());
        when(knowledgeMapper.selectById(3L)).thenReturn(existing);

        knowledgeService.submitForAudit(3L, "新标题", "新内容", "新分类", 7L);

        // 原知识不改动
        verify(knowledgeMapper, never()).updateById(any(Knowledge.class));
        verify(ragIngestionService, never()).deleteKnowledgeDocument(any());
        // 审核记录正常创建
        verify(auditMapper).insert(any(KnowledgeAudit.class));
    }

    // 提交审核：knowledgeId 对应知识不存在时抛 404，不创建孤儿审核记录
    @Test
    void submitForAudit_knowledgeMissing_throwsNotFound() {
        when(knowledgeMapper.selectById(3L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> knowledgeService.submitForAudit(3L, "标题", "内容", "分类", 7L));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
        assertEquals("知识不存在", exception.getMessage());
        verify(auditMapper, never()).insert(any(KnowledgeAudit.class));
        verifyNoInteractions(ragIngestionService, ragIngestionDispatcher);
    }

    // 查询待审核列表透传 mapper 结果
    @Test
    void getPendingAudits_returnsMapperList() {
        List<KnowledgeAudit> expected = List.of(new KnowledgeAudit());
        when(auditMapper.selectList(any())).thenReturn(expected);

        assertSame(expected, knowledgeService.getPendingAudits());
    }

    // 审核通过：审核记录不存在抛 404
    @Test
    void approveAudit_notFound_throwsNotFound() {
        when(auditMapper.selectById(9L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> knowledgeService.approveAudit(9L, 1L, "同意"));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
        verify(auditMapper, never()).updateById(any(KnowledgeAudit.class));
        verifyNoInteractions(knowledgeMapper, ragIngestionService, ragIngestionDispatcher);
    }

    // 审核通过：非 pending 状态抛 400 重复审批
    @Test
    void approveAudit_notPending_throwsBadRequest() {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("approved");
        when(auditMapper.selectById(1L)).thenReturn(audit);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> knowledgeService.approveAudit(1L, 8L, "同意"));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("审核记录已处理", exception.getMessage());
        verify(auditMapper, never()).updateById(any(KnowledgeAudit.class));
        verifyNoInteractions(knowledgeMapper, ragIngestionService, ragIngestionDispatcher);
    }

    // 审核通过（关联已有知识）：审核记录置 approved，知识更新为 ACTIVE 并同步向量库
    @Test
    void approveAudit_withKnowledgeId_updatesKnowledgeAndSyncsVector() {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("pending");
        audit.setKnowledgeId(5L);
        audit.setTitle("标题");
        audit.setContent("内容");
        audit.setCategory("分类");
        when(auditMapper.selectById(1L)).thenReturn(audit);

        KnowledgeAudit result = knowledgeService.approveAudit(1L, 8L, "同意");

        assertSame(audit, result);
        assertEquals("approved", result.getAuditStatus());
        assertEquals(8L, result.getAuditUserId());
        assertEquals("同意", result.getAuditComment());
        assertNotNull(result.getAuditTime());
        // 仅更新一次审核记录
        verify(auditMapper, times(1)).updateById(audit);
        // 已有知识更新为已发布
        ArgumentCaptor<Knowledge> captor = ArgumentCaptor.forClass(Knowledge.class);
        verify(knowledgeMapper).updateById(captor.capture());
        assertEquals(5L, captor.getValue().getId());
        assertEquals(KnowledgeStatus.ACTIVE.getCode(), captor.getValue().getStatus());
        // 派发 MQ 入库任务（先删后建由消费者完成）
        verify(ragIngestionDispatcher).dispatchKnowledgeUpsert(5L);
    }

    // 审核通过（新增知识场景）：创建正式知识记录并回填审核记录的 knowledgeId
    @Test
    void approveAudit_withoutKnowledgeId_createsKnowledgeAndBackfillsAudit() {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("pending");
        audit.setTitle("标题");
        audit.setContent("内容");
        audit.setCategory("分类");
        when(auditMapper.selectById(1L)).thenReturn(audit);

        knowledgeService.approveAudit(1L, 8L, null);

        // 新增正式知识记录，状态 ACTIVE
        ArgumentCaptor<Knowledge> captor = ArgumentCaptor.forClass(Knowledge.class);
        verify(knowledgeMapper).insert(captor.capture());
        assertEquals(KnowledgeStatus.ACTIVE.getCode(), captor.getValue().getStatus());
        // 审核记录更新两次：一次置状态，一次回填 knowledgeId
        verify(auditMapper, times(2)).updateById(audit);
        verify(knowledgeMapper, never()).updateById(any(Knowledge.class));
        // 派发 MQ 入库任务（id 由数据库生成，mock 下为 null）
        verify(ragIngestionDispatcher).dispatchKnowledgeUpsert(isNull());
    }

    // 审核通过：入库任务派发失败不影响审核结果（静默失败策略）
    @Test
    void approveAudit_vectorSyncFails_stillReturnsApproved() {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("pending");
        audit.setKnowledgeId(5L);
        audit.setContent("内容");
        when(auditMapper.selectById(1L)).thenReturn(audit);
        org.mockito.Mockito.doThrow(new RuntimeException("MQ 不可用"))
                .when(ragIngestionDispatcher).dispatchKnowledgeUpsert(5L);

        KnowledgeAudit result = knowledgeService.approveAudit(1L, 8L, "同意");

        assertEquals("approved", result.getAuditStatus());
    }

    // 审核拒绝：审核记录不存在抛 404
    @Test
    void rejectAudit_notFound_throwsNotFound() {
        when(auditMapper.selectById(9L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> knowledgeService.rejectAudit(9L, 1L, "不合适"));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
        verify(auditMapper, never()).updateById(any(KnowledgeAudit.class));
    }

    // 审核拒绝：非 pending 状态抛 400 重复审批
    @Test
    void rejectAudit_notPending_throwsBadRequest() {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("rejected");
        when(auditMapper.selectById(1L)).thenReturn(audit);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> knowledgeService.rejectAudit(1L, 8L, "拒绝"));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals("审核记录已处理", exception.getMessage());
        verify(auditMapper, never()).updateById(any(KnowledgeAudit.class));
        verifyNoInteractions(knowledgeMapper, ragIngestionService);
    }

    // 审核拒绝（关联 PENDING_REVIEW 知识）：记录置 rejected，知识置 REJECTED 并删除向量
    @Test
    void rejectAudit_pendingKnowledge_marksRejectedAndDeletesVector() {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("pending");
        audit.setKnowledgeId(5L);
        when(auditMapper.selectById(1L)).thenReturn(audit);
        Knowledge knowledge = new Knowledge();
        knowledge.setId(5L);
        knowledge.setStatus(KnowledgeStatus.PENDING_REVIEW.getCode());
        when(knowledgeMapper.selectById(5L)).thenReturn(knowledge);

        KnowledgeAudit result = knowledgeService.rejectAudit(1L, 8L, "内容不准确");

        assertSame(audit, result);
        assertEquals("rejected", result.getAuditStatus());
        assertEquals(8L, result.getAuditUserId());
        assertEquals("内容不准确", result.getAuditComment());
        assertNotNull(result.getAuditTime());
        // 知识状态置为已拒绝
        ArgumentCaptor<Knowledge> captor = ArgumentCaptor.forClass(Knowledge.class);
        verify(knowledgeMapper).updateById(captor.capture());
        assertEquals(KnowledgeStatus.REJECTED.getCode(), captor.getValue().getStatus());
        verify(ragIngestionService).deleteKnowledgeDocument(5L);
    }

    // 审核拒绝：关联 ACTIVE 知识时原知识保持不变
    @Test
    void rejectAudit_activeKnowledge_leavesUntouched() {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("pending");
        audit.setKnowledgeId(5L);
        when(auditMapper.selectById(1L)).thenReturn(audit);
        Knowledge knowledge = new Knowledge();
        knowledge.setId(5L);
        knowledge.setStatus(KnowledgeStatus.ACTIVE.getCode());
        when(knowledgeMapper.selectById(5L)).thenReturn(knowledge);

        knowledgeService.rejectAudit(1L, 8L, "拒绝");

        // 审核记录正常更新
        verify(auditMapper).updateById(audit);
        // ACTIVE 知识不改动
        verify(knowledgeMapper, never()).updateById(any(Knowledge.class));
        verifyNoInteractions(ragIngestionService);
    }

    // 审核拒绝：知识已被删除时仅更新审核记录，不触碰向量库
    @Test
    void rejectAudit_knowledgeMissing_onlyUpdatesAudit() {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("pending");
        audit.setKnowledgeId(5L);
        when(auditMapper.selectById(1L)).thenReturn(audit);
        when(knowledgeMapper.selectById(5L)).thenReturn(null);

        knowledgeService.rejectAudit(1L, 8L, "拒绝");

        verify(knowledgeMapper, never()).updateById(any(Knowledge.class));
        verifyNoInteractions(ragIngestionService);
    }

    // 审核拒绝：新增场景的审核记录（无 knowledgeId）不更新知识表
    @Test
    void rejectAudit_withoutKnowledgeId_onlyUpdatesAudit() {
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setAuditStatus("pending");
        when(auditMapper.selectById(1L)).thenReturn(audit);

        knowledgeService.rejectAudit(1L, 8L, "拒绝");

        verify(auditMapper).updateById(audit);
        verifyNoInteractions(knowledgeMapper, ragIngestionService);
    }
}
