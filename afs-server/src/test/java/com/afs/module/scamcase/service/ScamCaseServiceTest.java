package com.afs.module.scamcase.service;

import com.afs.exception.BusinessException;
import com.afs.enums.VectorStatus;
import com.afs.module.rag.ingestion.RagIngestionDispatcher;
import com.afs.module.rag.ingestion.RagIngestionService;
import com.afs.module.scamcase.entity.ScamCase;
import com.afs.module.scamcase.mapper.ScamCaseMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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

    @Mock
    private ScamCaseMapper scamCaseMapper;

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

    // 删除案例：先删向量文档再删数据库记录
    @Test
    void deleteCaseRemovesVectorAndRow() {
        scamCaseService.deleteCase(3L);

        verify(ragIngestionService).deleteScamCaseDocument(3L);
        verify(scamCaseMapper).deleteById(3L);
    }

    // 初始化默认案例：表为空时插入全部 7 条内置案例
    @Test
    void initDefaultCasesInsertsWhenTableEmpty() {
        when(scamCaseMapper.selectCount(any())).thenReturn(0L);

        scamCaseService.initDefaultCases();

        verify(scamCaseMapper, times(7)).insert(any(ScamCase.class));
    }

    // 初始化默认案例：已有数据时不重复插入
    @Test
    void initDefaultCasesSkipsWhenTableNotEmpty() {
        when(scamCaseMapper.selectCount(any())).thenReturn(3L);

        scamCaseService.initDefaultCases();

        verify(scamCaseMapper, never()).insert(any(ScamCase.class));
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

    private ScamCase buildCase(Long id, String title) {
        ScamCase scamCase = new ScamCase();
        scamCase.setId(id);
        scamCase.setTitle(title);
        scamCase.setType("电信诈骗");
        scamCase.setContent("正文内容");
        return scamCase;
    }
}
