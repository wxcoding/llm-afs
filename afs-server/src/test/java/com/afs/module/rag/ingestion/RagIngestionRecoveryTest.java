package com.afs.module.rag.ingestion;

import com.afs.enums.KnowledgeStatus;
import com.afs.enums.VectorStatus;
import com.afs.module.knowledge.entity.Knowledge;
import com.afs.module.knowledge.mapper.KnowledgeMapper;
import com.afs.module.scamcase.entity.ScamCase;
import com.afs.module.scamcase.mapper.ScamCaseMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * RagIngestionRecovery 单元测试
 *
 * 覆盖：启动时扫描到中断的入库任务则重新派发；无中断任务则不动作；
 * 核心校验 selectList 查询必须携带 ACTIVE + PENDING/PROCESSING 过滤条件。
 */
@ExtendWith(MockitoExtension.class)
class RagIngestionRecoveryTest {

    @Mock
    private KnowledgeMapper knowledgeMapper;
    @Mock
    private ScamCaseMapper scamCaseMapper;
    @Mock
    private RagIngestionDispatcher ragIngestionDispatcher;

    @InjectMocks
    private RagIngestionRecovery ragIngestionRecovery;

    // 无中断任务：两个 Mapper 均返回空，不派发任何任务
    @Test
    void run_noInterruptedTasks_doesNothing() {
        when(knowledgeMapper.selectList(any())).thenReturn(List.of());
        when(scamCaseMapper.selectList(any())).thenReturn(List.of());

        ragIngestionRecovery.run(null);

        verifyNoInteractions(ragIngestionDispatcher);
    }

    // 知识中断任务：selectList 入参必须携带 status=ACTIVE + vector_status IN (pending, processing)
    @Test
    void run_knowledgeBranch_queriesWithActiveStatusAndPendingProcessing() {
        when(knowledgeMapper.selectList(any())).thenReturn(List.of());
        when(scamCaseMapper.selectList(any())).thenReturn(List.of());

        ragIngestionRecovery.run(null);

        ArgumentCaptor<QueryWrapper<Knowledge>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(knowledgeMapper).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("status"), "知识分支过滤条件必须包含 status 列");
        var params = captor.getValue().getParamNameValuePairs();
        assertTrue(params.values().stream().anyMatch(v -> KnowledgeStatus.ACTIVE.getCode().equals(v)),
                "知识分支必须过滤 status = ACTIVE");
        assertTrue(params.values().stream().anyMatch(v -> VectorStatus.PENDING.getCode().equals(v)),
                "知识分支必须包含 PENDING vector_status");
        assertTrue(params.values().stream().anyMatch(v -> VectorStatus.PROCESSING.getCode().equals(v)),
                "知识分支必须包含 PROCESSING vector_status");
    }

    // 案例中断任务：selectList 入参必须携带 status=ACTIVE + vector_status IN (pending, processing)
    @Test
    void run_caseBranch_queriesWithActiveStatusAndPendingProcessing() {
        when(knowledgeMapper.selectList(any())).thenReturn(List.of());
        when(scamCaseMapper.selectList(any())).thenReturn(List.of());

        ragIngestionRecovery.run(null);

        ArgumentCaptor<QueryWrapper<ScamCase>> captor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(scamCaseMapper).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("status"), "案例分支过滤条件必须包含 status 列");
        var params = captor.getValue().getParamNameValuePairs();
        assertTrue(params.values().stream().anyMatch(v -> "ACTIVE".equals(v)),
                "案例分支必须过滤 status = ACTIVE");
        assertTrue(params.values().stream().anyMatch(v -> VectorStatus.PENDING.getCode().equals(v)),
                "案例分支必须包含 PENDING vector_status");
        assertTrue(params.values().stream().anyMatch(v -> VectorStatus.PROCESSING.getCode().equals(v)),
                "案例分支必须包含 PROCESSING vector_status");
    }

    // 存在知识中断任务：逐条重新派发
    @Test
    void run_interruptedKnowledge_redispatchesEach() {
        Knowledge k1 = new Knowledge();
        k1.setId(1L);
        Knowledge k2 = new Knowledge();
        k2.setId(2L);
        when(knowledgeMapper.selectList(any())).thenReturn(List.of(k1, k2));
        when(scamCaseMapper.selectList(any())).thenReturn(List.of());

        ragIngestionRecovery.run(null);

        verify(ragIngestionDispatcher).dispatchKnowledgeUpsert(1L);
        verify(ragIngestionDispatcher).dispatchKnowledgeUpsert(2L);
    }

    // 存在案例中断任务：逐条重新派发
    @Test
    void run_interruptedCases_redispatchesEach() {
        ScamCase c1 = new ScamCase();
        c1.setId(10L);
        ScamCase c2 = new ScamCase();
        c2.setId(20L);
        when(knowledgeMapper.selectList(any())).thenReturn(List.of());
        when(scamCaseMapper.selectList(any())).thenReturn(List.of(c1, c2));

        ragIngestionRecovery.run(null);

        verify(ragIngestionDispatcher).dispatchScamCaseUpsert(10L);
        verify(ragIngestionDispatcher).dispatchScamCaseUpsert(20L);
    }
}
