package com.afs.module.scamcase.service;

import com.afs.common.PageResult;
import com.afs.exception.BusinessException;
import com.afs.enums.ContentStatus;
import com.afs.enums.VectorStatus;
import com.afs.module.rag.ingestion.RagIngestionDispatcher;
import com.afs.module.rag.ingestion.RagIngestionService;
import com.afs.module.scamcase.entity.CaseAudit;
import com.afs.module.scamcase.entity.ScamCase;
import com.afs.module.scamcase.mapper.CaseAuditMapper;
import com.afs.module.scamcase.mapper.ScamCaseMapper;
import com.afs.util.AuditSupport;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 诈骗案例服务类
 * 
 * 负责诈骗案例的增删改查、向量同步等业务逻辑
 *
 * @author guanwx
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class ScamCaseService {

    /** 诈骗案例数据访问接口 */
    private final ScamCaseMapper scamCaseMapper;

    /** 诈骗案例审核记录 Mapper */
    private final CaseAuditMapper caseAuditMapper;

    /** RAG 向量入库服务，用于案例向量索引的增删 */
    private final RagIngestionService ragIngestionService;

    /** RAG 入库任务派发器，用于异步派发案例向量入库任务 */
    private final RagIngestionDispatcher ragIngestionDispatcher;

    /**
     * 获取所有案例（按创建时间倒序）
     *
     * @return 案例列表
     */
    public List<ScamCase> getAllCases() {
        return scamCaseMapper.selectList(new QueryWrapper<ScamCase>().orderByDesc("create_time"));
    }

    /**
     * 按类型获取案例（按创建时间倒序）
     *
     * @param type 案例类型
     * @return 该类型的案例列表
     */
    public List<ScamCase> getCasesByType(String type) {
        return scamCaseMapper.selectList(
                new QueryWrapper<ScamCase>().eq("type", type).orderByDesc("create_time")
        );
    }

    /**
     * 服务端分页查询诈骗案例，筛选条件下推 SQL
     *
     * @param pageNum  页号（从 1 开始）
     * @param pageSize 每页大小
     * @param type     案例类型筛选（可选）
     * @param status   状态筛选（可选）；同时匹配业务状态 status 或向量状态 vector_status
     * @param keyword  关键词（可选）；LIKE 匹配 title / content / type
     * @param admin    是否管理员；非管理员强制追加 status = ACTIVE
     * @return 分页结果
     */
    public PageResult<ScamCase> pageCases(int pageNum, int pageSize,
                                           String type, String status,
                                           String keyword, boolean admin) {
        LambdaQueryWrapper<ScamCase> wrapper = new LambdaQueryWrapper<>();

        if (!admin) {
            wrapper.eq(ScamCase::getStatus, ContentStatus.ACTIVE.getCode());
        }

        if (type != null && !type.isBlank()) {
            wrapper.eq(ScamCase::getType, type);
        }

        if (status != null && !status.isBlank()) {
            wrapper.and(w -> w.eq(ScamCase::getStatus, status)
                    .or()
                    .eq(ScamCase::getVectorStatus, status));
        }

        if (keyword != null && !keyword.isBlank()) {
            wrapper.and(w -> w.like(ScamCase::getTitle, keyword)
                    .or()
                    .like(ScamCase::getContent, keyword)
                    .or()
                    .like(ScamCase::getType, keyword));
        }

        wrapper.orderByDesc(ScamCase::getUpdateTime)
                .orderByDesc(ScamCase::getId);

        Page<ScamCase> page = scamCaseMapper.selectPage(
                new Page<>(pageNum, pageSize), wrapper);

        return new PageResult<>(page.getRecords(), page.getTotal(),
                (int) page.getCurrent(), (int) page.getSize());
    }

    /**
     * 根据 ID 获取案例详情
     *
     * @param id 案例 ID
     * @return 案例详情；不存在时返回 null
     */
    public ScamCase getCaseById(Long id) {
        return scamCaseMapper.selectById(id);
    }

    /**
     * 新增案例：管理员直接发布，状态 ACTIVE；入库后若内容非空则派发异步向量入库任务
     *
     * @param scamCase 案例信息
     * @return 入库后的案例（含生成的 ID）
     */
    public ScamCase addCase(ScamCase scamCase) {
        LocalDateTime now = LocalDateTime.now();
        scamCase.setStatus(ContentStatus.ACTIVE.getCode());
        scamCase.setCreateTime(now);
        scamCase.setUpdateTime(now);
        scamCaseMapper.insert(scamCase);
        
        if (scamCase.getContent() != null && !scamCase.getContent().isEmpty()) {
            ragIngestionDispatcher.dispatchScamCaseUpsert(scamCase.getId());
        }
        return scamCase;
    }

    /**
     * 更新案例：更新数据库后派发异步向量入库任务
     *
     * @param id       案例 ID
     * @param scamCase 更新的案例信息
     * @return 更新后的案例
     */
    public ScamCase updateCase(Long id, ScamCase scamCase) {
        ScamCase existing = scamCaseMapper.selectById(id);
        if (existing == null) {
            throw BusinessException.notFound("案例不存在");
        }
        
        existing.setTitle(scamCase.getTitle());
        existing.setType(scamCase.getType());
        existing.setContent(scamCase.getContent());
        existing.setTips(scamCase.getTips());
        existing.setUpdateTime(LocalDateTime.now());
        
        scamCaseMapper.updateById(existing);

        // 派发异步入库任务：消费者回读最新内容，先删后建；空内容由消费者清除索引
        ragIngestionDispatcher.dispatchScamCaseUpsert(id);
        return existing;
    }

    /**
     * 删除案例：同事务清理向量索引 → 审核记录 → 业务行
     *
     * @param id 案例 ID
     */
    @Transactional
    public void deleteCase(Long id) {
        ragIngestionService.deleteScamCaseDocument(id);
        caseAuditMapper.delete(new QueryWrapper<CaseAudit>().eq("case_id", id));
        scamCaseMapper.deleteById(id);
    }



    /**
     * 启动时补齐缺失的案例索引：只派发尚未建立索引的案例，不清空已有索引。
     *
     * <p>原实现先清空全部案例索引再全量重建，一旦 Embedding 不可用（如额度耗尽），
     * 索引已被清空而重建全部失败，会导致案例检索彻底失效。改为按缺失补齐后，
     * 任何失败都不会破坏已有索引；全新环境下 rag_chunk 为空，等价于全量新建。</p>
     *
     * @return 本次派发的案例数量
     */
    public int syncMissingToVectorStore() {
        Set<Long> indexedIds = ragIngestionService.listIndexedSourceIds("scamcase");
        List<ScamCase> allCases = scamCaseMapper.selectList(
                new QueryWrapper<ScamCase>().eq("status", ContentStatus.ACTIVE.getCode()));
        int dispatched = 0;
        for (ScamCase c : allCases) {
            boolean failed = VectorStatus.FAILED.getCode().equals(c.getVectorStatus());
            boolean missing = !indexedIds.contains(c.getId());
            if (c.getContent() != null && !c.getContent().isBlank() && (missing || failed)) {
                ragIngestionDispatcher.dispatchScamCaseUpsert(c.getId());
                dispatched++;
            }
        }
        log.info("案例向量补缺：派发 {} 条", dispatched);
        return dispatched;
    }

    /**
     * 统计案例向量化状态分布。
     *
     * @return 各状态数量 Map（pending / processing / success / failed）
     */
    public Map<String, Long> getVectorStatusStats() {
        List<Map<String, Object>> rows = scamCaseMapper.selectMaps(
                new QueryWrapper<ScamCase>()
                        .select("vector_status as status", "count(*) as cnt")
                        .groupBy("vector_status")
        );
        Map<String, Long> stats = new HashMap<>();
        stats.put("pending", 0L);
        stats.put("processing", 0L);
        stats.put("success", 0L);
        stats.put("failed", 0L);
        for (Map<String, Object> row : rows) {
            String status = (String) row.get("status");
            Long cnt = ((Number) row.get("cnt")).longValue();
            if (status != null && stats.containsKey(status.toLowerCase())) {
                stats.put(status.toLowerCase(), cnt);
            }
        }
        return stats;
    }

    // ==================== 审核流程 ====================

    /**
     * 提交案例审核申请（普通用户新增/修改时调用）。
     *
     * @param caseId       案例 ID（新增时为 null）
     * @param title        案例标题
     * @param type         案例类型
     * @param content      案例内容
     * @param tips         防范提示
     * @param submitUserId 提交人用户 ID
     * @return 创建的审核记录
     */
    @Transactional
    public CaseAudit submitForAudit(Long caseId, String title, String type,
                                     String content, String tips, Long submitUserId) {
        if (caseId != null) {
            // 已有案例：校验存在性，不存在则抛 404；不改动原记录状态与索引
            ScamCase existing = scamCaseMapper.selectById(caseId);
            if (existing == null) {
                throw BusinessException.notFound("案例不存在");
            }
        } else {
            // 新增案例：直接创建待审核状态的记录
            ScamCase scamCase = new ScamCase();
            scamCase.setTitle(title);
            scamCase.setType(type);
            scamCase.setContent(content);
            scamCase.setTips(tips);
            scamCase.setStatus(ContentStatus.PENDING_REVIEW.getCode());
            scamCase.setCreateTime(LocalDateTime.now());
            scamCase.setUpdateTime(LocalDateTime.now());
            scamCaseMapper.insert(scamCase);
            caseId = scamCase.getId();
        }

        // 创建审核记录
        CaseAudit audit = new CaseAudit();
        audit.setCaseId(caseId);
        audit.setTitle(title);
        audit.setType(type);
        audit.setContent(content);
        audit.setTips(tips);
        audit.setAuditStatus("pending");
        audit.setSubmitUserId(submitUserId);
        audit.setSubmitTime(LocalDateTime.now());
        caseAuditMapper.insert(audit);

        return audit;
    }

    /**
     * 获取待审核案例列表（按提交时间倒序）。
     *
     * @return 待审核记录列表
     */
    public List<CaseAudit> getPendingAudits() {
        return caseAuditMapper.selectList(new QueryWrapper<CaseAudit>()
                .eq("audit_status", "pending").orderByDesc("submit_time"));
    }

    /**
     * 审核通过：案例状态变 ACTIVE，派发异步入库任务。
     *
     * @param auditId    审核记录 ID
     * @param auditUserId 审核人 ID
     * @param comment    审核意见
     * @return 更新后的审核记录
     */
    @Transactional
    public CaseAudit approveAudit(Long auditId, Long auditUserId, String comment) {
        CaseAudit audit = AuditSupport.requirePendingAudit(caseAuditMapper, auditId, CaseAudit::getAuditStatus);

        // 前置校验关联案例存在，防止孤儿审核记录被假"审批成功"
        if (audit.getCaseId() == null || scamCaseMapper.selectById(audit.getCaseId()) == null) {
            throw BusinessException.notFound("案例不存在");
        }

        // 更新审核记录
        AuditSupport.fillDecision(audit, auditUserId, comment, "approved",
                CaseAudit::setAuditStatus, CaseAudit::setAuditUserId,
                CaseAudit::setAuditComment, CaseAudit::setAuditTime);
        caseAuditMapper.updateById(audit);

        if (audit.getCaseId() != null) {
            // 更新案例内容 + 状态
            ScamCase scamCase = new ScamCase();
            scamCase.setId(audit.getCaseId());
            scamCase.setTitle(audit.getTitle());
            scamCase.setType(audit.getType());
            scamCase.setContent(audit.getContent());
            scamCase.setTips(audit.getTips());
            scamCase.setStatus(ContentStatus.ACTIVE.getCode());
            scamCase.setUpdateTime(LocalDateTime.now());
            scamCaseMapper.updateById(scamCase);

            // 事务提交后再派发入库任务
            dispatchAfterCommit(audit.getCaseId());
        }
        return audit;
    }

    /**
     * 审核拒绝：仅当关联案例当前为 PENDING_REVIEW 时才置 REJECTED 并清除索引。
     *
     * @param auditId    审核记录 ID
     * @param auditUserId 审核人 ID
     * @param comment    拒绝原因
     * @return 更新后的审核记录
     */
    @Transactional
    public CaseAudit rejectAudit(Long auditId, Long auditUserId, String comment) {
        CaseAudit audit = AuditSupport.requirePendingAudit(caseAuditMapper, auditId, CaseAudit::getAuditStatus);

        // 前置校验关联案例存在，防止孤儿审核记录被假"审批拒绝"
        if (audit.getCaseId() == null || scamCaseMapper.selectById(audit.getCaseId()) == null) {
            throw BusinessException.notFound("案例不存在");
        }

        // 更新审核记录
        AuditSupport.fillDecision(audit, auditUserId, comment, "rejected",
                CaseAudit::setAuditStatus, CaseAudit::setAuditUserId,
                CaseAudit::setAuditComment, CaseAudit::setAuditTime);
        caseAuditMapper.updateById(audit);

        // 仅当关联案例当前为 PENDING_REVIEW 时才改动，避免下架已发布内容
        if (audit.getCaseId() != null) {
            ScamCase scamCase = scamCaseMapper.selectById(audit.getCaseId());
            if (scamCase != null && ContentStatus.PENDING_REVIEW.getCode().equals(scamCase.getStatus())) {
                scamCase.setStatus(ContentStatus.REJECTED.getCode());
                scamCase.setVectorStatus(VectorStatus.PENDING.getCode());
                scamCaseMapper.updateById(scamCase);
                ragIngestionService.deleteScamCaseDocument(audit.getCaseId());
            }
        }
        return audit;
    }

    /**
     * 事务提交后派发案例入库任务。
     */
    private void dispatchAfterCommit(Long caseId) {
        Runnable dispatch = () -> {
            try {
                ragIngestionDispatcher.dispatchScamCaseUpsert(caseId);
            } catch (Exception e) {
                log.error("案例向量入库任务派发失败 [{}]: {}", caseId, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch.run();
                }
            });
        } else {
            dispatch.run();
        }
    }
}
