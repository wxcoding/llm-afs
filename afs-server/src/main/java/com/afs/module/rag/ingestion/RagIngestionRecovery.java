package com.afs.module.rag.ingestion;

import com.afs.enums.ContentStatus;
import com.afs.enums.KnowledgeStatus;
import com.afs.enums.VectorStatus;
import com.afs.module.knowledge.entity.Knowledge;
import com.afs.module.knowledge.mapper.KnowledgeMapper;
import com.afs.module.scamcase.entity.ScamCase;
import com.afs.module.scamcase.mapper.ScamCaseMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * RAG 入库任务中断恢复。
 *
 * 入库任务在线程池的内存队列中排队，服务重启/发布会丢失未执行的任务
 * （业务记录已落库，但向量化没完成）。启动时扫描仍处于
 * PENDING / PROCESSING 状态的知识记录和案例记录并重新派发，
 * 保证"重启不丢任务"。
 * @author guanwx
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class RagIngestionRecovery implements ApplicationRunner {

    /** 知识库记录 Mapper */
    private final KnowledgeMapper knowledgeMapper;

    /** 诈骗案例记录 Mapper */
    private final ScamCaseMapper scamCaseMapper;

    /** 入库任务派发器，用于重新派发中断的入库任务 */
    private final RagIngestionDispatcher ragIngestionDispatcher;

    /**
     * 应用启动后扫描处于 PENDING / PROCESSING 状态的知识记录和案例记录并重新派发入库。
     *
     * @param args 应用启动参数
     */
    @Override
    public void run(ApplicationArguments args) {
        // 知识库中断任务
        List<Knowledge> interruptedKnowledge = knowledgeMapper.selectList(new QueryWrapper<Knowledge>()
                .eq("status", KnowledgeStatus.ACTIVE.getCode())
                .in("vector_status", VectorStatus.PENDING.getCode(), VectorStatus.PROCESSING.getCode()));
        if (!interruptedKnowledge.isEmpty()) {
            log.info("[RAG入库] 知识库发现 {} 条中断任务，重新派发", interruptedKnowledge.size());
            for (Knowledge knowledge : interruptedKnowledge) {
                ragIngestionDispatcher.dispatchKnowledgeUpsert(knowledge.getId());
            }
        }

        // 案例库中断任务（仅 ACTIVE 状态需要重新派发）
        List<ScamCase> interruptedCases = scamCaseMapper.selectList(new QueryWrapper<ScamCase>()
                .eq("status", ContentStatus.ACTIVE.getCode())
                .in("vector_status", VectorStatus.PENDING.getCode(), VectorStatus.PROCESSING.getCode()));
        if (!interruptedCases.isEmpty()) {
            log.info("[RAG入库] 案例库发现 {} 条中断任务，重新派发", interruptedCases.size());
            for (ScamCase scamCase : interruptedCases) {
                ragIngestionDispatcher.dispatchScamCaseUpsert(scamCase.getId());
            }
        }
    }
}
