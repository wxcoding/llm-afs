package com.afs.module.knowledge.service;

import com.afs.common.PageResult;
import com.afs.enums.KnowledgeStatus;
import com.afs.enums.VectorStatus;
import com.afs.exception.BusinessException;
import com.afs.module.knowledge.entity.Knowledge;
import com.afs.module.knowledge.entity.KnowledgeAudit;
import com.afs.module.knowledge.mapper.KnowledgeAuditMapper;
import com.afs.module.knowledge.mapper.KnowledgeMapper;
import com.afs.module.knowledge.vo.BatchUploadResultVO;
import com.afs.module.rag.ingestion.RagIngestionDispatcher;
import com.afs.module.rag.ingestion.RagIngestionService;
import com.afs.module.rag.search.RagSearchService;
import com.afs.util.DocumentParser;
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
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 知识库服务类
 *
 * 负责知识库的增删改查、文档上传、向量同步、审核流程等核心业务逻辑
 *
 * @author guanwx
 */
@RequiredArgsConstructor
@Slf4j
@Service
public class KnowledgeService {

    /** 知识库条目 Mapper */
    private final KnowledgeMapper knowledgeMapper;

    /** 知识库审核记录 Mapper */
    private final KnowledgeAuditMapper auditMapper;

    /** RAG 向量入库服务 */
    private final RagIngestionService ragIngestionService;

    /** RAG 入库任务派发器 */
    private final RagIngestionDispatcher ragIngestionDispatcher;

    /** RAG 语义检索服务 */
    private final RagSearchService ragSearchService;

    /**
     * 获取所有知识库文档
     *
     * @return 知识库列表，按创建时间倒序排列
     */
    public List<Knowledge> getAllKnowledge() {
        return knowledgeMapper.selectList(new QueryWrapper<Knowledge>().orderByDesc("create_time"));
    }

    /**
     * 按分类获取知识库文档
     *
     * @param category 分类名称
     * @return 该分类下的知识库列表，按创建时间倒序排列
     */
    public List<Knowledge> getKnowledgeByCategory(String category) {
        return knowledgeMapper.selectList(
                new QueryWrapper<Knowledge>().eq("category", category).orderByDesc("create_time")
        );
    }

    /**
     * 服务端分页查询知识库文档，筛选条件下推 SQL
     *
     * @param pageNum  页号（从 1 开始）
     * @param pageSize 每页大小
     * @param category 分类筛选（可选）
     * @param status   状态筛选（可选）；同时匹配业务状态 status 或向量状态 vector_status
     * @param keyword  关键词（可选）；LIKE 匹配 title / content / category
     * @param admin    是否管理员；非管理员强制追加 status = ACTIVE
     * @return 分页结果
     */
    public PageResult<Knowledge> pageKnowledge(int pageNum, int pageSize,
                                               String category, String status,
                                               String keyword, boolean admin) {
        LambdaQueryWrapper<Knowledge> wrapper = new LambdaQueryWrapper<>();

        // 非管理员：只看已发布
        if (!admin) {
            wrapper.eq(Knowledge::getStatus, KnowledgeStatus.ACTIVE.getCode());
        }

        if (category != null && !category.isBlank()) {
            wrapper.eq(Knowledge::getCategory, category);
        }

        if (status != null && !status.isBlank()) {
            // 同时匹配业务状态或向量状态，用括号 OR 避免和其他条件优先级错配
            wrapper.and(w -> w.eq(Knowledge::getStatus, status)
                    .or()
                    .eq(Knowledge::getVectorStatus, status));
        }

        if (keyword != null && !keyword.isBlank()) {
            wrapper.and(w -> w.like(Knowledge::getTitle, keyword)
                    .or()
                    .like(Knowledge::getContent, keyword)
                    .or()
                    .like(Knowledge::getCategory, keyword));
        }

        wrapper.orderByDesc(Knowledge::getUpdateTime)
                .orderByDesc(Knowledge::getId);

        Page<Knowledge> page = knowledgeMapper.selectPage(
                new Page<>(pageNum, pageSize), wrapper);

        return new PageResult<>(page.getRecords(), page.getTotal(),
                (int) page.getCurrent(), (int) page.getSize());
    }

    /**
     * 根据 ID 获取知识库文档
     *
     * @param id 知识库ID
     * @return 知识库对象，不存在时返回 null
     */
    public Knowledge getKnowledgeById(Long id) {
        return knowledgeMapper.selectById(id);
    }

    /**
     * 添加知识库文档
     * 
     * @param knowledge 知识库实体对象
     * @return 创建成功的知识库对象
     */
    public Knowledge addKnowledge(Knowledge knowledge) {
        LocalDateTime now = LocalDateTime.now();
        knowledge.setCreateTime(now);
        knowledge.setUpdateTime(now);
        // 默认状态为 ACTIVE（直接发布）
        if (knowledge.getStatus() == null || knowledge.getStatus().isEmpty()) {
            knowledge.setStatus(KnowledgeStatus.ACTIVE.getCode());
        }
        knowledgeMapper.insert(knowledge);

        // 发布状态且内容非空时派发异步入库任务（提交后进独立线程池执行）
        if (KnowledgeStatus.ACTIVE.getCode().equals(knowledge.getStatus()) && knowledge.getContent() != null && !knowledge.getContent().isEmpty()) {
            dispatchAfterCommit(knowledge.getId());
        }
        return knowledge;
    }

    /**
     * 更新知识库文档
     * 
     * @param id 知识库ID
     * @param knowledge 更新内容
     * @return 更新后的知识库对象
     * @throws RuntimeException 知识不存在时抛出异常
     */
    public Knowledge updateKnowledge(Long id, Knowledge knowledge) {
        Knowledge existing = knowledgeMapper.selectById(id);
        if (existing == null) {
            throw BusinessException.notFound("知识不存在");
        }
        
        // 更新字段
        existing.setTitle(knowledge.getTitle());
        existing.setCategory(knowledge.getCategory());
        existing.setContent(knowledge.getContent());
        existing.setUpdateTime(LocalDateTime.now());
        
        knowledgeMapper.updateById(existing);

        // 派发异步入库任务：消费者回读最新内容，先删后建；非发布/空内容由消费者清除索引
        dispatchAfterCommit(id);
        return existing;
    }

    /**
     * 删除知识库文档
     *
     * <p>同一事务内删除向量索引（含 rag_chunk 账本）、审核记录以及知识库行，
     * 避免残留引用已删除条目的孤儿数据。</p>
     *
     * @param id 知识库ID
     */
    @Transactional
    public void deleteKnowledge(Long id) {
        // 向量索引（含 rag_chunk 账本）与业务行同事务删除，失败时整体回滚
        ragIngestionService.deleteKnowledgeDocument(id);

        // 清理审核记录，防止审核列表引用已删除条目
        auditMapper.delete(new QueryWrapper<KnowledgeAudit>().eq("knowledge_id", id));

        knowledgeMapper.deleteById(id);
    }

    /**
     * 按关键词搜索知识库文档，匹配标题、内容或分类
     *
     * @param keyword 搜索关键词
     * @return 匹配的知识库列表，按创建时间倒序排列
     */
    public List<Knowledge> searchKnowledge(String keyword) {
        return knowledgeMapper.selectList(
                new QueryWrapper<Knowledge>()
                        .like("title", keyword)
                        .or()
                        .like("content", keyword)
                        .or()
                        .like("category", keyword)
                        .orderByDesc("create_time")
        );
    }

    /**
     * 语义搜索，基于向量相似度检索指定来源。
     *
     * <p>sourceType="knowledge" 时固定限定知识库；sourceType="scamcase" 时
     * 可附加 caseType 进一步按案例类型过滤；其他值直接抛 400。</p>
     *
     * @param query      搜索查询
     * @param topK       返回结果数量
     * @param sourceType 检索来源，"knowledge"/"scamcase"；null 或空视为 knowledge
     * @param caseType   可选的案例类型过滤，仅 sourceType=scamcase 时生效
     * @return 带元数据的搜索结果列表
     * @throws BusinessException sourceType 非法时抛出
     */
    public List<Map<String, Object>> semanticSearch(String query, int topK,
                                                    String sourceType, String caseType) {
        Map<String, Object> filters = buildSemanticFilters(sourceType, caseType);
        return ragSearchService.searchWithMetadata(query, topK, filters);
    }

    /**
     * 根据来源类型构造检索过滤条件。
     */
    private Map<String, Object> buildSemanticFilters(String sourceType, String caseType) {
        String normalized = (sourceType == null || sourceType.isBlank())
                ? "knowledge" : sourceType.trim();
        return switch (normalized) {
            case "knowledge" -> Map.of("type", "knowledge");
            case "scamcase" -> (caseType != null && !caseType.isBlank())
                    ? Map.of("caseType", caseType.trim())
                    : Map.of("type", "scamcase");
            default -> throw BusinessException.badRequest("不支持的检索来源类型: " + sourceType);
        };
    }



    /**
     * 启动时补齐知识库向量索引：派发缺失或上次失败、且有内容的已发布知识。
     *
     * <p>不信任 vector_status 判断索引是否存在（清表重建后状态仍是 SUCCESS 会漏派），
     * 但 FAILED 必须重试：并发重建时可能出现切片已写入、状态却被另一个任务改成失败，
     * 只按 rag_chunk 判断会永久卡在“索引失败”。写入端使用 upsert，重试是幂等的。</p>
     *
     * @return 本次派发的知识数量
     */
    public int syncPendingToVectorStore() {
        Set<Long> indexedIds = ragIngestionService.listIndexedSourceIds("knowledge");
        List<Knowledge> active = knowledgeMapper.selectList(new QueryWrapper<Knowledge>()
                .eq("status", KnowledgeStatus.ACTIVE.getCode()));

        int dispatched = 0;
        for (Knowledge k : active) {
            boolean failed = VectorStatus.FAILED.getCode().equals(k.getVectorStatus());
            boolean missing = !indexedIds.contains(k.getId());
            if (k.getContent() != null && !k.getContent().isBlank() && (missing || failed)) {
                ragIngestionDispatcher.dispatchKnowledgeUpsert(k.getId());
                dispatched++;
            }
        }
        log.info("知识库向量补缺：派发 {} 条", dispatched);
        return dispatched;
    }

    /** 上传文件大小上限（10MB） */
    private static final long MAX_FILE_SIZE = 10 * 1024 * 1024;

    /**
     * 上传文档，解析文件内容并创建知识库条目
     *
     * @param file 上传的文件，支持 PDF、Word、Markdown、Excel、TXT 等格式，最大 10MB
     * @param category 文档分类，为空时自动推断
     * @param title 文档标题，为空时从文件名提取
     * @return 创建成功的知识库对象
     * @throws BusinessException 文件为空、格式不支持、超限或解析失败时抛出
     */
    public Knowledge uploadDocument(MultipartFile file, String category, String title) {
        if (file.isEmpty()) {
            throw BusinessException.badRequest("请选择要上传的文件");
        }

        String fileName = file.getOriginalFilename();
        if (fileName == null || fileName.isEmpty()) {
            throw BusinessException.badRequest("文件名不能为空");
        }

        String lowerFileName = fileName.toLowerCase();
        if (!lowerFileName.endsWith(".pdf") && !lowerFileName.endsWith(".docx") &&
                !lowerFileName.endsWith(".doc") && !lowerFileName.endsWith(".md") &&
                !lowerFileName.endsWith(".markdown") && !lowerFileName.endsWith(".txt") &&
                !lowerFileName.endsWith(".xlsx") && !lowerFileName.endsWith(".xls")) {
            throw BusinessException.badRequest("不支持的文件格式，请上传 PDF、Word、Markdown、Excel 或文本文件");
        }

        if (file.getSize() > MAX_FILE_SIZE) {
            throw BusinessException.badRequest("文件大小超过限制（最大 10MB）");
        }

        final Map<String, Object> parseResult;
        try {
            parseResult = DocumentParser.parseDocument(file);
        } catch (Exception e) {
            throw BusinessException.badRequest("文档处理失败: " + e.getMessage());
        }

        String content = (String) parseResult.get("content");
        String documentType = (String) parseResult.get("documentType");

        if (content == null || content.trim().isEmpty()) {
            throw BusinessException.badRequest("无法从文档中提取内容");
        }

        content = content.trim().replaceAll("\\s+", " ");

        if (title == null || title.trim().isEmpty()) {
            title = DocumentParser.extractTitle(fileName);
        }

        if (category == null || category.trim().isEmpty()) {
            category = DocumentParser.suggestCategory(fileName, content);
        }

        Knowledge knowledge = new Knowledge();
        knowledge.setTitle(title);
        knowledge.setCategory(category);
        knowledge.setContent(content);
        knowledge.setDocumentType(documentType);
        knowledge.setSourceFile(fileName);
        knowledge.setFileSize(file.getSize());
        knowledge.setCharCount((Integer) parseResult.get("charCount"));

        return addKnowledge(knowledge);
    }

    /**
     * 批量上传文档，逐个解析并创建知识库条目
     *
     * @param files 上传的文件列表
     * @param category 文档分类，为空时自动推断
     * @return 批量上传结果，包含成功数、失败数及失败原因
     * @throws BusinessException 文件列表为空时抛出
     */
    public BatchUploadResultVO uploadDocumentsBatch(MultipartFile[] files, String category) {
        if (files == null || files.length == 0) {
            throw BusinessException.badRequest("请选择要上传的文件");
        }

        int successCount = 0;
        int failCount = 0;
        StringBuilder failMessages = new StringBuilder();

        for (MultipartFile file : files) {
            String fileName = file.getOriginalFilename();
            try {
                uploadDocument(file, category, null);
                successCount++;
            } catch (Exception e) {
                failCount++;
                if (failMessages.length() > 0) {
                    failMessages.append("; ");
                }
                failMessages.append(fileName).append(": ").append(e.getMessage());
            }
        }

        return new BatchUploadResultVO(successCount, failCount, failMessages.toString());
    }

    // ==================== 审核流程 ====================

    /**
     * 提交知识审核申请
     *
     * <p>支持两种场景：
     * 1. 新增知识：knowledgeId为null，创建新的知识条目并提交审核
     * 2. 修改知识：knowledgeId不为null，只创建审核记录，不改动原记录（审批通过时才写入）
     *
     * @param knowledgeId 知识条目ID（新增时为null）
     * @param title 知识标题
     * @param content 知识内容
     * @param category 知识分类
     * @param submitUserId 提交人ID
     * @return 创建的审核记录实体
     */
    @Transactional
    public KnowledgeAudit submitForAudit(Long knowledgeId, String title, String content, String category, Long submitUserId) {
        if (knowledgeId != null) {
            // 已有知识：校验存在性，不存在则抛 404；不改动原记录状态与索引
            Knowledge existing = knowledgeMapper.selectById(knowledgeId);
            if (existing == null) {
                throw BusinessException.notFound("知识不存在");
            }
        } else {
            // 新增知识，直接创建待审核状态的记录
            Knowledge knowledge = new Knowledge();
            knowledge.setTitle(title);
            knowledge.setContent(content);
            knowledge.setCategory(category);
            knowledge.setStatus(KnowledgeStatus.PENDING_REVIEW.getCode());
            knowledge.setCreateTime(LocalDateTime.now());
            knowledge.setUpdateTime(LocalDateTime.now());
            knowledgeMapper.insert(knowledge);
            knowledgeId = knowledge.getId();
        }

        // 创建审核记录
        KnowledgeAudit audit = new KnowledgeAudit();
        audit.setKnowledgeId(knowledgeId);
        audit.setTitle(title);
        audit.setContent(content);
        audit.setCategory(category);
        audit.setAuditStatus("pending");
        audit.setSubmitUserId(submitUserId);
        audit.setSubmitTime(LocalDateTime.now());
        auditMapper.insert(audit);

        return audit;
    }

    /**
     * 获取待审核列表
     *
     * @return 待审核的知识列表，按提交时间倒序排列
     */
    public List<KnowledgeAudit> getPendingAudits() {
        return auditMapper.selectList(new QueryWrapper<KnowledgeAudit>()
                .eq("audit_status", "pending").orderByDesc("submit_time"));
    }

    /**
     * 审核通过
     *
     * <p>审核通过后的操作：
     * 1. 更新审核记录状态为已通过
     * 2. 更新知识条目状态为已发布（ACTIVE）
     * 3. 同步向量库（失败不影响审核结果）
     *
     * @param auditId 审核记录ID
     * @param auditUserId 审核人ID
     * @param comment 审核意见
     * @return 更新后的审核记录实体
     */
    @Transactional
    public KnowledgeAudit approveAudit(Long auditId, Long auditUserId, String comment) {
        KnowledgeAudit audit = AuditSupport.requirePendingAudit(auditMapper, auditId, KnowledgeAudit::getAuditStatus);

        // 更新审核记录状态
        AuditSupport.fillDecision(audit, auditUserId, comment, "approved",
                KnowledgeAudit::setAuditStatus, KnowledgeAudit::setAuditUserId,
                KnowledgeAudit::setAuditComment, KnowledgeAudit::setAuditTime);
        auditMapper.updateById(audit);

        if (audit.getKnowledgeId() != null) {
            // 更新现有知识状态为已发布
            Knowledge knowledge = new Knowledge();
            knowledge.setId(audit.getKnowledgeId());
            knowledge.setTitle(audit.getTitle());
            knowledge.setContent(audit.getContent());
            knowledge.setCategory(audit.getCategory());
            knowledge.setStatus(KnowledgeStatus.ACTIVE.getCode());
            knowledge.setUpdateTime(LocalDateTime.now());
            knowledgeMapper.updateById(knowledge);

            // 事务提交后再派发异步入库任务，避免消费者回读到未提交的旧内容
            dispatchAfterCommit(audit.getKnowledgeId());
        } else {
            // 新增知识（审核通过后创建正式记录）
            Knowledge knowledge = new Knowledge();
            knowledge.setTitle(audit.getTitle());
            knowledge.setContent(audit.getContent());
            knowledge.setCategory(audit.getCategory());
            knowledge.setStatus(KnowledgeStatus.ACTIVE.getCode());
            knowledge.setCreateTime(LocalDateTime.now());
            knowledge.setUpdateTime(LocalDateTime.now());
            knowledgeMapper.insert(knowledge);

            // 更新审核记录关联的知识ID
            audit.setKnowledgeId(knowledge.getId());
            auditMapper.updateById(audit);

            // 事务提交后再派发异步入库任务，避免消费者回读到未提交的旧内容
            dispatchAfterCommit(knowledge.getId());
        }
        return audit;
    }

    /**
     * 审核拒绝
     *
     * <p>拒绝后的操作：
     * 1. 更新审核记录状态为已拒绝
     * 2. 如果关联知识当前为 PENDING_REVIEW，才置 REJECTED 并清除索引；其他状态（如 ACTIVE）保持不动
     *
     * @param auditId 审核记录ID
     * @param auditUserId 审核人ID
     * @param comment 拒绝原因
     * @return 更新后的审核记录实体
     */
    @Transactional
    public KnowledgeAudit rejectAudit(Long auditId, Long auditUserId, String comment) {
        KnowledgeAudit audit = AuditSupport.requirePendingAudit(auditMapper, auditId, KnowledgeAudit::getAuditStatus);

        // 更新审核记录状态
        AuditSupport.fillDecision(audit, auditUserId, comment, "rejected",
                KnowledgeAudit::setAuditStatus, KnowledgeAudit::setAuditUserId,
                KnowledgeAudit::setAuditComment, KnowledgeAudit::setAuditTime);
        auditMapper.updateById(audit);

        // 仅当关联知识当前为 PENDING_REVIEW 时才改动，避免下架已发布内容
        if (audit.getKnowledgeId() != null) {
            Knowledge knowledge = knowledgeMapper.selectById(audit.getKnowledgeId());
            if (knowledge != null && KnowledgeStatus.PENDING_REVIEW.getCode().equals(knowledge.getStatus())) {
                knowledge.setStatus(KnowledgeStatus.REJECTED.getCode());
                knowledge.setVectorStatus(VectorStatus.PENDING.getCode());
                knowledgeMapper.updateById(knowledge);
                ragIngestionService.deleteKnowledgeDocument(knowledge.getId());
            }
        }
        return audit;
    }

    /**
     * 事务提交后再派发入库任务：异步消费者会回读数据库，提交前派发会读到旧内容；
     * 无活动事务时立即派发。派发失败不影响已提交数据，索引缺失由启动补缺兜底。
     *
     * @param knowledgeId 知识库记录主键
     */
    private void dispatchAfterCommit(Long knowledgeId) {
        Runnable dispatch = () -> {
            try {
                ragIngestionDispatcher.dispatchKnowledgeUpsert(knowledgeId);
            } catch (Exception e) {
                log.error("向量入库任务派发失败，索引可能未更新，将在下次启动时自动补缺 [{}]: {}",
                        knowledgeId, e.getMessage());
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

    /**
     * 获取知识库向量化状态统计，按 vector_status 分组计数
     *
     * @return 各状态的数量映射，key 为 VectorStatus 枚举码，value 为计数
     */
    public Map<String, Long> getVectorStatusStats() {
        QueryWrapper<Knowledge> wrapper = new QueryWrapper<Knowledge>()
                .select("vector_status", "COUNT(*) AS cnt")
                .groupBy("vector_status");
        List<Map<String, Object>> rows = knowledgeMapper.selectMaps(wrapper);
        return rows.stream().collect(Collectors.toMap(
                m -> (String) m.get("vector_status"),
                m -> ((Number) m.get("cnt")).longValue(),
                (a, b) -> a
        ));
    }

    // 向量入库走线程池异步链路：见 RagIngestionDispatcher / RagIngestionProcessor / RagIngestionRecovery
}
