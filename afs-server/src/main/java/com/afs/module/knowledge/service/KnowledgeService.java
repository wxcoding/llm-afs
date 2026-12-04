package com.afs.module.knowledge.service;

import com.afs.enums.KnowledgeStatus;
import com.afs.enums.VectorStatus;
import com.afs.exception.BusinessException;
import com.afs.module.knowledge.entity.Knowledge;
import com.afs.module.knowledge.entity.KnowledgeAudit;
import com.afs.module.knowledge.entity.KnowledgeTag;
import com.afs.module.knowledge.entity.KnowledgeTagRelation;
import com.afs.module.knowledge.entity.KnowledgeVersion;
import com.afs.module.knowledge.mapper.KnowledgeAuditMapper;
import com.afs.module.knowledge.mapper.KnowledgeMapper;
import com.afs.module.knowledge.mapper.KnowledgeTagMapper;
import com.afs.module.knowledge.mapper.KnowledgeTagRelationMapper;
import com.afs.module.knowledge.mapper.KnowledgeVersionMapper;
import com.afs.module.knowledge.vo.BatchUploadResultVO;
import com.afs.module.rag.ingestion.RagIngestionDispatcher;
import com.afs.module.rag.ingestion.RagIngestionService;
import com.afs.module.rag.search.RagSearchService;
import com.afs.util.DocumentParser;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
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
 * 负责知识库的增删改查、文档上传、向量同步等核心业务逻辑，
 * 以及标签管理、版本控制、审核流程等增强功能
 *
 * @author guanwx
 */
@RequiredArgsConstructor
@Slf4j
@Service
public class KnowledgeService {

    /** 知识库条目 Mapper */
    private final KnowledgeMapper knowledgeMapper;

    /** 知识库标签 Mapper */
    private final KnowledgeTagMapper tagMapper;

    /** 知识库与标签关联关系 Mapper */
    private final KnowledgeTagRelationMapper tagRelationMapper;

    /** 知识库版本记录 Mapper */
    private final KnowledgeVersionMapper versionMapper;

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
        knowledge.setCreateTime(LocalDateTime.now());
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
        
        knowledgeMapper.updateById(existing);

        // 派发异步入库任务：消费者回读最新内容，先删后建；非发布/空内容由消费者清除索引
        dispatchAfterCommit(id);
        return existing;
    }

    /**
     * 删除知识库文档
     *
     * <p>同一事务内删除向量索引（含 rag_chunk 账本）、标签关系（并回退标签计数）、
     * 版本与审核记录以及知识库行，避免残留引用已删除条目的孤儿数据。</p>
     *
     * @param id 知识库ID
     */
    @Transactional
    public void deleteKnowledge(Long id) {
        // 向量索引（含 rag_chunk 账本）与业务行同事务删除，失败时整体回滚
        ragIngestionService.deleteKnowledgeDocument(id);

        // 清理标签关系并回退计数，保持标签列表计数与关联一致
        List<KnowledgeTagRelation> relations = tagRelationMapper.selectList(
                new QueryWrapper<KnowledgeTagRelation>().eq("knowledge_id", id));
        for (KnowledgeTagRelation relation : relations) {
            tagMapper.update(null, new UpdateWrapper<KnowledgeTag>().eq("id", relation.getTagId())
                    .setSql("knowledge_count = knowledge_count - 1"));
        }
        tagRelationMapper.delete(new QueryWrapper<KnowledgeTagRelation>().eq("knowledge_id", id));

        // 清理版本与审核记录，防止历史回滚/审核列表引用已删除条目
        versionMapper.delete(new QueryWrapper<KnowledgeVersion>().eq("knowledge_id", id));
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
     * 初始化默认知识库，知识库为空时写入内置的反诈知识条目
     */
    @Transactional
    public void initDefaultKnowledge() {
        if (knowledgeMapper.selectCount(new QueryWrapper<Knowledge>()) == 0) {
            Knowledge k1 = new Knowledge();
            k1.setTitle("防范电信诈骗的十个凡是");
            k1.setCategory("防范技巧");
            k1.setContent("""
                1. 凡是自称公检法要求汇款的
                2. 凡是让你汇款到'安全账户'的
                3. 凡是通知中奖、领取补贴要你先交钱的
                4. 凡是通知'家属'出事先要汇款的
                5. 凡是电话中索要个人信息和银行卡信息的
                6. 凡是让你开通网银接受检查的
                7. 凡是自称领导(老板)要求打款的
                8. 凡是陌生网站(链接)要求登记银行卡信息的
                9. 凡是QQ、微信要求转账汇款的
                10. 凡是高收益投资、稳赚不赔的

                遇到以上情况一律是诈骗！
                """);
            k1.setCreateTime(LocalDateTime.now());
            knowledgeMapper.insert(k1);

            Knowledge k2 = new Knowledge();
            k2.setTitle("六个一律要记牢");
            k2.setCategory("防范技巧");
            k2.setContent("""
                1. 接电话，只要一谈到银行卡，一律挂掉
                2. 接电话，只要一谈到中奖了，一律挂掉
                3. 接电话，只要一谈到是公检法税务或领导干部的，一律挂掉
                4. 所有短信，但凡让点击链接的，一律删掉
                5. 微信不认识的人发来的链接，一律不点
                6. 所有170/171开头的电话，一律不接

                记住这六个一律，远离电信诈骗！
                """);
            k2.setCreateTime(LocalDateTime.now());
            knowledgeMapper.insert(k2);

            Knowledge k3 = new Knowledge();
            k3.setTitle("常见诈骗类型大盘点");
            k3.setCategory("诈骗类型");
            k3.setContent("""
                【电信诈骗】
                - 冒充公检法诈骗
                - 冒充客服退款诈骗
                - 虚假中奖诈骗
                - 钓鱼短信诈骗

                【网络诈骗】
                - 刷单返利诈骗
                - 虚假购物诈骗
                - 网络游戏诈骗
                - 虚假招聘诈骗

                【情感诈骗】
                - 杀猪盘诈骗
                - 婚恋交友诈骗
                - 冒充熟人诈骗

                【投资诈骗】
                - 虚假投资理财
                - 非法集资
                - 虚拟币传销
                - 原始股骗局
                """);
            k3.setCreateTime(LocalDateTime.now());
            knowledgeMapper.insert(k3);

            Knowledge k4 = new Knowledge();
            k4.setTitle("遇到诈骗怎么办");
            k4.setCategory("应对方法");
            k4.setContent("""
                1. 保持冷静，不要恐慌
                2. 立即停止一切操作，不要继续转账
                3. 保留所有证据（聊天记录、转账凭证、对方联系方式等）
                4. 第一时间拨打110报警
                5. 拨打12321举报诈骗信息
                6. 如已转账，立即联系银行冻结账户
                7. 及时修改密码，防止再次被骗
                8. 告知家人朋友，防止他们也被骗

                记住：被骗后及时报警，有可能追回损失！
                """);
            k4.setCreateTime(LocalDateTime.now());
            knowledgeMapper.insert(k4);

            Knowledge k5 = new Knowledge();
            k5.setTitle("如何保护个人信息");
            k5.setCategory("防范技巧");
            k5.setContent("""
                【个人信息保护指南】

                1. 身份证复印件要注明用途
                2. 快递单要撕碎或涂抹后再丢弃
                3. 不在社交平台晒机票、火车票、护照等
                4. 不随意连接公共WiFi
                5. 手机验证码不要告诉任何人
                6. 银行卡密码要定期更换
                7. 不在不明网站填写个人信息
                8. 及时注销不再使用的账户

                【注意】
                - 官方客服不会索要验证码
                - 不会有安全账户
                - 不会要求你转账
                """);
            k5.setCreateTime(LocalDateTime.now());
            knowledgeMapper.insert(k5);

            Knowledge k6 = new Knowledge();
            k6.setTitle("刷单返利诈骗详解");
            k6.setCategory("诈骗类型");
            k6.setContent("""
                【什么是刷单返利诈骗】
                刷单返利诈骗是目前发案率最高的电信网络诈骗类型，占所有电信网络诈骗案件的近三分之一。

                【常见套路】
                1. 第一步：通过群聊、短视频等渠道发布兼职刷单广告
                2. 第二步：先让受害人做小额任务，并真实返利，建立信任
                3. 第三步：诱导受害人下载虚假APP或进入虚假网站
                4. 第四步：要求做大额任务，以"连单""卡单"等理由拒绝返现
                5. 第五步：受害人投入越来越多，最终血本无归

                【识别要点】
                - 所有刷单都是违法行为
                - 正规平台不会要求先充值再做任务
                - "轻松赚钱""日入过百"都是诱饵
                - 一旦开始做大额任务，基本就是骗局

                【防范建议】
                - 不要相信任何刷单兼职信息
                - 不要下载陌生人推荐的APP
                - 不要向陌生账户转账
                """);
            k6.setCreateTime(LocalDateTime.now());
            knowledgeMapper.insert(k6);

            Knowledge k7 = new Knowledge();
            k7.setTitle("冒充公检法诈骗详解");
            k7.setCategory("诈骗类型");
            k7.setContent("""
                【什么是冒充公检法诈骗】
                骗子冒充公安、检察院、法院等机关工作人员，以受害人涉嫌犯罪为由，要求配合调查并转账。

                【常见套路】
                1. 来电自称是公安机关/检察院/法院工作人员
                2. 声称你涉嫌洗钱、非法出入境等犯罪
                3. 要求添加QQ/微信进行"线上办案"
                4. 发送伪造的"逮捕令""通缉令"
                5. 要求将资金转入"安全账户"进行核查
                6. 威胁如果不配合将面临法律后果

                【识别要点】
                - 公检法不会通过电话办案
                - 公检法不会通过QQ/微信发送法律文书
                - 公检法不存在所谓的"安全账户"
                - 不会要求你转账到任何账户

                【防范建议】
                - 接到此类电话立即挂断
                - 有疑问请拨打110或到当地派出所咨询
                - 不要添加陌生人QQ/微信
                - 不要点击不明链接或下载不明软件
                """);
            k7.setCreateTime(LocalDateTime.now());
            knowledgeMapper.insert(k7);
        }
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

    // ==================== 标签管理 ====================

    /**
     * 创建知识标签
     *
     * @param name 标签名称，用于标识和展示
     * @param color 标签颜色，用于前端展示区分
     * @param description 标签描述，说明标签用途
     * @return 创建成功的标签实体，包含自动生成的ID
     */
    public KnowledgeTag createTag(String name, String color, String description) {
        KnowledgeTag tag = new KnowledgeTag();
        tag.setName(name);
        tag.setColor(color);
        tag.setDescription(description);
        tag.setKnowledgeCount(0);
        tag.setCreateTime(LocalDateTime.now());
        tagMapper.insert(tag);
        return tag;
    }

    /**
     * 获取所有标签列表
     *
     * @return 所有标签实体列表
     */
    public List<KnowledgeTag> getAllTags() {
        return tagMapper.selectList(new QueryWrapper<>());
    }

    /**
     * 删除标签（级联删除关联关系）
     *
     * @param tagId 要删除的标签ID
     */
    @Transactional
    public void deleteTag(Long tagId) {
        // 先删除关联关系，再删除标签
        tagRelationMapper.delete(new QueryWrapper<KnowledgeTagRelation>().eq("tag_id", tagId));
        tagMapper.deleteById(tagId);
    }

    /**
     * 为知识条目添加标签
     *
     * @param knowledgeId 知识条目ID
     * @param tagId 标签ID
     */
    @Transactional
    public void addTagToKnowledge(Long knowledgeId, Long tagId) {
        // 创建关联记录
        KnowledgeTagRelation relation = new KnowledgeTagRelation();
        relation.setKnowledgeId(knowledgeId);
        relation.setTagId(tagId);
        relation.setCreateTime(LocalDateTime.now());
        tagRelationMapper.insert(relation);

        // 更新标签关联计数
        tagMapper.update(null, new UpdateWrapper<KnowledgeTag>().eq("id", tagId)
                .setSql("knowledge_count = knowledge_count + 1"));
    }

    /**
     * 从知识条目移除标签
     *
     * @param knowledgeId 知识条目ID
     * @param tagId 标签ID
     */
    @Transactional
    public void removeTagFromKnowledge(Long knowledgeId, Long tagId) {
        // 删除关联记录
        tagRelationMapper.delete(new QueryWrapper<KnowledgeTagRelation>()
                .eq("knowledge_id", knowledgeId).eq("tag_id", tagId));
        // 更新标签关联计数
        tagMapper.update(null, new UpdateWrapper<KnowledgeTag>().eq("id", tagId)
                .setSql("knowledge_count = knowledge_count - 1"));
    }

    /**
     * 获取知识条目关联的所有标签
     *
     * @param knowledgeId 知识条目ID
     * @return 标签列表，如果没有关联则返回空列表
     */
    public List<KnowledgeTag> getTagsForKnowledge(Long knowledgeId) {
        // 查询关联关系
        List<KnowledgeTagRelation> relations = tagRelationMapper.selectList(
                new QueryWrapper<KnowledgeTagRelation>().eq("knowledge_id", knowledgeId));
        // 提取标签ID
        List<Long> tagIds = relations.stream().map(KnowledgeTagRelation::getTagId).collect(Collectors.toList());
        if (tagIds.isEmpty()) return List.of();
        // 查询标签详情
        return tagMapper.selectList(new QueryWrapper<KnowledgeTag>().in("id", tagIds));
    }

    // ==================== 版本控制 ====================

    /**
     * 保存知识版本记录
     *
     * @param knowledgeId 知识条目ID
     * @param title 版本标题
     * @param content 版本内容
     * @param changeSummary 变更摘要，描述本次修改内容
     * @param operatorId 操作人ID
     * @return 创建的版本记录实体
     */
    public KnowledgeVersion saveVersion(Long knowledgeId, String title, String content, String changeSummary, Long operatorId) {
        KnowledgeVersion version = new KnowledgeVersion();
        version.setKnowledgeId(knowledgeId);
        version.setTitle(title);
        version.setContent(content);
        version.setChangeSummary(changeSummary);
        version.setOperatorId(operatorId);
        version.setCreateTime(LocalDateTime.now());
        versionMapper.insert(version);
        return version;
    }

    /**
     * 获取知识条目的版本历史
     *
     * @param knowledgeId 知识条目ID
     * @return 版本历史列表，按创建时间倒序排列（最新版本在前）
     */
    public List<KnowledgeVersion> getVersionHistory(Long knowledgeId) {
        return versionMapper.selectList(new QueryWrapper<KnowledgeVersion>()
                .eq("knowledge_id", knowledgeId).orderByDesc("create_time"));
    }

    /**
     * 回滚到指定版本
     *
     * <p>回滚逻辑：
     * 1. 先保存当前版本作为历史记录（记录回滚操作）
     * 2. 将知识条目恢复到指定版本的内容
     *
     * @param versionId 目标版本ID
     * @return 回滚到的版本实体，如果版本不存在则返回null
     * @throws BusinessException 版本所属知识条目已被删除时抛出 404
     */
    @Transactional
    public KnowledgeVersion rollbackToVersion(Long versionId) {
        KnowledgeVersion version = versionMapper.selectById(versionId);
        if (version != null) {
            // 获取当前知识状态；历史遗留的孤儿版本可能指向已删除条目
            Knowledge knowledge = knowledgeMapper.selectById(version.getKnowledgeId());
            if (knowledge == null) {
                throw BusinessException.notFound("知识不存在，无法回滚");
            }
            // 保存当前状态作为新版本（记录回滚操作）
            saveVersion(knowledge.getId(), knowledge.getTitle(), knowledge.getContent(),
                    "回滚到版本 " + versionId, null);
            // 恢复到目标版本内容
            knowledge.setTitle(version.getTitle());
            knowledge.setContent(version.getContent());
            knowledgeMapper.updateById(knowledge);
            // 派发异步入库任务：发布状态重建索引，非发布状态由消费者清除索引
            dispatchAfterCommit(knowledge.getId());
        }
        return version;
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
        KnowledgeAudit audit = auditMapper.selectById(auditId);
        if (audit == null) {
            throw BusinessException.notFound("审核记录不存在");
        }
        if (!"pending".equals(audit.getAuditStatus())) {
            throw BusinessException.badRequest("审核记录已处理");
        }

        // 更新审核记录状态
        audit.setAuditStatus("approved");
        audit.setAuditUserId(auditUserId);
        audit.setAuditComment(comment);
        audit.setAuditTime(LocalDateTime.now());
        auditMapper.updateById(audit);

        if (audit.getKnowledgeId() != null) {
            // 更新现有知识状态为已发布
            Knowledge knowledge = new Knowledge();
            knowledge.setId(audit.getKnowledgeId());
            knowledge.setTitle(audit.getTitle());
            knowledge.setContent(audit.getContent());
            knowledge.setCategory(audit.getCategory());
            knowledge.setStatus(KnowledgeStatus.ACTIVE.getCode());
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
        KnowledgeAudit audit = auditMapper.selectById(auditId);
        if (audit == null) {
            throw BusinessException.notFound("审核记录不存在");
        }
        if (!"pending".equals(audit.getAuditStatus())) {
            throw BusinessException.badRequest("审核记录已处理");
        }

        // 更新审核记录状态
        audit.setAuditStatus("rejected");
        audit.setAuditUserId(auditUserId);
        audit.setAuditComment(comment);
        audit.setAuditTime(LocalDateTime.now());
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
