package com.afs.module.knowledge.service;

import com.afs.enums.KnowledgeStatus;
import com.afs.enums.VectorStatus;
import com.afs.exception.BusinessException;
import com.afs.module.knowledge.entity.Knowledge;
import com.afs.module.knowledge.entity.KnowledgeTagRelation;
import com.afs.module.knowledge.mapper.KnowledgeAuditMapper;
import com.afs.module.knowledge.mapper.KnowledgeMapper;
import com.afs.module.knowledge.mapper.KnowledgeTagMapper;
import com.afs.module.knowledge.mapper.KnowledgeTagRelationMapper;
import com.afs.module.knowledge.mapper.KnowledgeVersionMapper;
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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * KnowledgeService 基础 CRUD 与向量同步单元测试
 *
 * 覆盖：列表/分类/ID 查询、新增（默认状态与向量同步分支）、更新（不存在异常、
 * ACTIVE 重同步、非 ACTIVE 仅删向量）、删除、关键词搜索、语义搜索委托、
 * 默认知识初始化（空库插入/非空跳过）、向量补缺（按 rag_chunk 账本只派发缺失条目）
 */
@ExtendWith(MockitoExtension.class)
class KnowledgeServiceCrudTest {

    @Mock
    private KnowledgeMapper knowledgeMapper;
    @Mock
    private KnowledgeTagMapper tagMapper;
    @Mock
    private KnowledgeTagRelationMapper tagRelationMapper;
    @Mock
    private KnowledgeVersionMapper versionMapper;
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

    // 查询全部知识列表
    @Test
    void getAllKnowledge_returnsMapperList() {
        List<Knowledge> expected = List.of(new Knowledge(), new Knowledge());
        when(knowledgeMapper.selectList(any())).thenReturn(expected);

        assertSame(expected, knowledgeService.getAllKnowledge());
        verify(knowledgeMapper).selectList(any());
    }

    // 按分类查询知识列表
    @Test
    void getKnowledgeByCategory_returnsMapperList() {
        List<Knowledge> expected = List.of(new Knowledge());
        when(knowledgeMapper.selectList(any())).thenReturn(expected);

        assertSame(expected, knowledgeService.getKnowledgeByCategory("防范技巧"));
    }

    // 按 ID 查询直接透传 mapper 结果
    @Test
    void getKnowledgeById_delegatesToMapper() {
        Knowledge knowledge = new Knowledge();
        when(knowledgeMapper.selectById(1L)).thenReturn(knowledge);

        assertSame(knowledge, knowledgeService.getKnowledgeById(1L));
    }

    // 新增时状态为空，默认置为 ACTIVE 且同步向量库
    @Test
    void addKnowledge_nullStatus_defaultsActiveAndSyncsVector() {
        Knowledge knowledge = new Knowledge();
        knowledge.setTitle("标题");
        knowledge.setCategory("分类");
        knowledge.setContent("内容");

        Knowledge result = knowledgeService.addKnowledge(knowledge);

        assertEquals(KnowledgeStatus.ACTIVE.getCode(), result.getStatus());
        assertNotNull(result.getCreateTime());
        verify(knowledgeMapper).insert(knowledge);
        // ACTIVE 且内容非空，派发 MQ 入库任务（id 由数据库生成，mock 下为 null）
        verify(ragIngestionDispatcher).dispatchKnowledgeUpsert(isNull());
    }

    // 新增时状态为空字符串，同样按默认 ACTIVE 处理
    @Test
    void addKnowledge_emptyStatus_defaultsActive() {
        Knowledge knowledge = new Knowledge();
        knowledge.setStatus("");
        knowledge.setContent("内容");

        Knowledge result = knowledgeService.addKnowledge(knowledge);

        assertEquals(KnowledgeStatus.ACTIVE.getCode(), result.getStatus());
    }

    // 草稿状态新增不同步向量库
    @Test
    void addKnowledge_draftStatus_skipsVectorSync() {
        Knowledge knowledge = new Knowledge();
        knowledge.setStatus(KnowledgeStatus.DRAFT.getCode());
        knowledge.setContent("内容");

        knowledgeService.addKnowledge(knowledge);

        verifyNoInteractions(ragIngestionDispatcher);
    }

    // ACTIVE 状态但内容为空，不派发入库任务
    @Test
    void addKnowledge_emptyContent_skipsVectorSync() {
        Knowledge knowledge = new Knowledge();
        knowledge.setContent("");

        knowledgeService.addKnowledge(knowledge);

        verifyNoInteractions(ragIngestionDispatcher);
    }

    // 更新不存在的知识抛出 404 业务异常
    @Test
    void updateKnowledge_notFound_throwsBusinessException() {
        when(knowledgeMapper.selectById(9L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> knowledgeService.updateKnowledge(9L, new Knowledge()));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatus());
        assertEquals("知识不存在", exception.getMessage());
        verifyNoInteractions(ragIngestionService, ragIngestionDispatcher);
    }

    // 更新 ACTIVE 知识：字段被覆盖并派发入库任务（先删后建由消费者完成）
    @Test
    void updateKnowledge_active_resyncsVectorStore() {
        Knowledge existing = new Knowledge();
        existing.setStatus(KnowledgeStatus.ACTIVE.getCode());
        when(knowledgeMapper.selectById(1L)).thenReturn(existing);

        Knowledge update = new Knowledge();
        update.setTitle("新标题");
        update.setCategory("新分类");
        update.setContent("新内容");

        Knowledge result = knowledgeService.updateKnowledge(1L, update);

        assertEquals("新标题", result.getTitle());
        assertEquals("新分类", result.getCategory());
        assertEquals("新内容", result.getContent());
        verify(knowledgeMapper).updateById(existing);
        verify(ragIngestionDispatcher).dispatchKnowledgeUpsert(1L);
    }

    // 更新非 ACTIVE 知识：同样派发任务，索引清除由消费者负责
    @Test
    void updateKnowledge_nonActive_dispatchesUpsert() {
        Knowledge existing = new Knowledge();
        existing.setStatus(KnowledgeStatus.PENDING_REVIEW.getCode());
        when(knowledgeMapper.selectById(1L)).thenReturn(existing);

        Knowledge update = new Knowledge();
        update.setContent("内容");

        knowledgeService.updateKnowledge(1L, update);

        verify(ragIngestionDispatcher).dispatchKnowledgeUpsert(1L);
        verify(ragIngestionService, never()).addKnowledgeDocument(any(), any(), any(), any());
    }

    // 删除知识：先删向量再删数据库记录
    @Test
    void deleteKnowledge_deletesVectorThenRow() {
        knowledgeService.deleteKnowledge(3L);

        verify(ragIngestionService).deleteKnowledgeDocument(3L);
        verify(knowledgeMapper).deleteById(3L);
    }

    // 删除知识：级联清理标签关系（逐个回退计数）、版本与审核记录
    @Test
    void deleteKnowledge_cascadesTagRelationsVersionsAndAudits() {
        KnowledgeTagRelation r1 = new KnowledgeTagRelation();
        r1.setTagId(7L);
        KnowledgeTagRelation r2 = new KnowledgeTagRelation();
        r2.setTagId(8L);
        when(tagRelationMapper.selectList(any())).thenReturn(List.of(r1, r2));

        knowledgeService.deleteKnowledge(3L);

        verify(ragIngestionService).deleteKnowledgeDocument(3L);
        verify(tagMapper, times(2)).update(isNull(), any());
        verify(tagRelationMapper).delete(any());
        verify(versionMapper).delete(any());
        verify(auditMapper).delete(any());
        verify(knowledgeMapper).deleteById(3L);
    }

    // 关键词搜索透传 mapper 结果
    @Test
    void searchKnowledge_returnsMapperList() {
        List<Knowledge> expected = List.of(new Knowledge());
        when(knowledgeMapper.selectList(any())).thenReturn(expected);

        assertSame(expected, knowledgeService.searchKnowledge("诈骗"));
    }

    // 语义搜索：默认限定知识库，filters 固定为 type=knowledge
    @Test
    void semanticSearch_delegatesToRagSearchService_knowledgeOnly() {
        List<Map<String, Object>> expected = List.of(Map.of("id", 1L));
        when(ragSearchService.searchWithMetadata("查询", 5, Map.of("type", "knowledge"))).thenReturn(expected);

        assertSame(expected, knowledgeService.semanticSearch("查询", 5, "knowledge", null));
        verify(ragSearchService).searchWithMetadata("查询", 5, Map.of("type", "knowledge"));
    }

    // 语义搜索：sourceType=scamcase + caseType 时，filters 为 caseType 复合条件
    @Test
    void semanticSearch_scamcaseWithCaseType_passesCaseTypeFilter() {
        List<Map<String, Object>> expected = List.of(Map.of("id", 2L));
        when(ragSearchService.searchWithMetadata("查询", 5, Map.of("caseType", "电信诈骗")))
                .thenReturn(expected);

        assertSame(expected, knowledgeService.semanticSearch("查询", 5, "scamcase", "电信诈骗"));
        verify(ragSearchService).searchWithMetadata("查询", 5, Map.of("caseType", "电信诈骗"));
    }

    // 语义搜索：sourceType=scamcase 但 caseType 为空时，退回 type=scamcase
    @Test
    void semanticSearch_scamcaseWithoutCaseType_usesTypeFilter() {
        List<Map<String, Object>> expected = List.of(Map.of("id", 3L));
        when(ragSearchService.searchWithMetadata("查询", 5, Map.of("type", "scamcase")))
                .thenReturn(expected);

        assertSame(expected, knowledgeService.semanticSearch("查询", 5, "scamcase", null));
        verify(ragSearchService).searchWithMetadata("查询", 5, Map.of("type", "scamcase"));
    }

    // 语义搜索：非法 sourceType 抛 BusinessException
    @Test
    void semanticSearch_invalidSourceType_throws() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> knowledgeService.semanticSearch("查询", 5, "unknown", null));
        assertEquals("不支持的检索来源类型: unknown", ex.getMessage());
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }

    // 空库初始化默认知识：插入 7 条预置内容
    @Test
    void initDefaultKnowledge_emptyDb_insertsPresetKnowledge() {
        when(knowledgeMapper.selectCount(any())).thenReturn(0L);

        knowledgeService.initDefaultKnowledge();

        verify(knowledgeMapper, times(7)).insert(any(Knowledge.class));
    }

    // 非空库跳过初始化
    @Test
    void initDefaultKnowledge_nonEmptyDb_skipsInsert() {
        when(knowledgeMapper.selectCount(any())).thenReturn(3L);

        knowledgeService.initDefaultKnowledge();

        verify(knowledgeMapper, never()).insert(any(Knowledge.class));
    }

    // 向量补缺：以 rag_chunk 为账本，只派发未索引、ACTIVE 且内容非空的条目
    @Test
    void syncPendingToVectorStore_dispatchesOnlyMissingNonEmptyContent() {
        when(ragIngestionService.listIndexedSourceIds("knowledge")).thenReturn(Set.of(21L));
        Knowledge indexed = new Knowledge();
        indexed.setId(21L);
        indexed.setStatus(KnowledgeStatus.ACTIVE.getCode());
        indexed.setContent("content");
        Knowledge missing = new Knowledge();
        missing.setId(22L);
        missing.setStatus(KnowledgeStatus.ACTIVE.getCode());
        missing.setContent("content");
        Knowledge blankContent = new Knowledge();
        blankContent.setId(23L);
        blankContent.setStatus(KnowledgeStatus.ACTIVE.getCode());
        blankContent.setContent(" ");
        when(knowledgeMapper.selectList(any())).thenReturn(List.of(indexed, missing, blankContent));

        int dispatched = knowledgeService.syncPendingToVectorStore();

        assertEquals(1, dispatched);
        verify(ragIngestionDispatcher, times(1)).dispatchKnowledgeUpsert(22L);
    }

    // 上次失败的知识即使 rag_chunk 已有切片也要重试，把失败状态修正为成功
    @Test
    void syncPendingToVectorStore_retriesFailedEvenIfIndexed() {
        when(ragIngestionService.listIndexedSourceIds("knowledge")).thenReturn(Set.of(31L));
        Knowledge failed = new Knowledge();
        failed.setId(31L);
        failed.setStatus(KnowledgeStatus.ACTIVE.getCode());
        failed.setContent("content");
        failed.setVectorStatus(VectorStatus.FAILED.getCode());
        when(knowledgeMapper.selectList(any())).thenReturn(List.of(failed));

        int dispatched = knowledgeService.syncPendingToVectorStore();

        assertEquals(1, dispatched);
        verify(ragIngestionDispatcher).dispatchKnowledgeUpsert(31L);
    }

    // 更新时将 DTO 字段拷贝到已存在的实体上（通过捕获参数验证）
    @Test
    void updateKnowledge_copiesFieldsOntoExistingEntity() {
        Knowledge existing = new Knowledge();
        existing.setStatus(KnowledgeStatus.DRAFT.getCode());
        when(knowledgeMapper.selectById(2L)).thenReturn(existing);

        Knowledge update = new Knowledge();
        update.setTitle("A");
        update.setCategory("B");
        update.setContent("C");
        knowledgeService.updateKnowledge(2L, update);

        ArgumentCaptor<Knowledge> captor = ArgumentCaptor.forClass(Knowledge.class);
        verify(knowledgeMapper).updateById(captor.capture());
        assertEquals("A", captor.getValue().getTitle());
        assertEquals("B", captor.getValue().getCategory());
        assertEquals("C", captor.getValue().getContent());
    }

    // 事务激活时派发延迟到提交之后，避免异步消费者读到未提交的旧内容
    @Test
    void updateKnowledge_defersDispatchUntilAfterCommit() {
        Knowledge existing = new Knowledge();
        existing.setStatus(KnowledgeStatus.ACTIVE.getCode());
        when(knowledgeMapper.selectById(1L)).thenReturn(existing);
        Knowledge update = new Knowledge();
        update.setContent("内容");

        TransactionSynchronizationManager.initSynchronization();
        try {
            knowledgeService.updateKnowledge(1L, update);
            // 事务未提交前不派发
            verify(ragIngestionDispatcher, never()).dispatchKnowledgeUpsert(1L);

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);
            verify(ragIngestionDispatcher).dispatchKnowledgeUpsert(1L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // 派发失败只记录日志，不影响已完成的写操作
    @Test
    void updateKnowledge_dispatchFailure_doesNotPropagate() {
        Knowledge existing = new Knowledge();
        existing.setStatus(KnowledgeStatus.ACTIVE.getCode());
        when(knowledgeMapper.selectById(1L)).thenReturn(existing);
        doThrow(new RuntimeException("pool down"))
                .when(ragIngestionDispatcher).dispatchKnowledgeUpsert(1L);

        Knowledge result = assertDoesNotThrow(
                () -> knowledgeService.updateKnowledge(1L, new Knowledge()));

        assertNotNull(result);
        verify(knowledgeMapper).updateById(existing);
    }
}
