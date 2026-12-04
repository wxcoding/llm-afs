package com.afs.module.scamcase.service;

import com.afs.exception.BusinessException;
import com.afs.enums.VectorStatus;
import com.afs.module.rag.ingestion.RagIngestionDispatcher;
import com.afs.module.rag.ingestion.RagIngestionService;
import com.afs.module.scamcase.entity.CaseAudit;
import com.afs.module.scamcase.entity.ScamCase;
import com.afs.module.scamcase.mapper.CaseAuditMapper;
import com.afs.module.scamcase.mapper.ScamCaseMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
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
        scamCase.setStatus("ACTIVE");
        scamCase.setCreateTime(LocalDateTime.now());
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
     * 初始化默认诈骗案例：表为空时插入内置示例案例
     */
    public void initDefaultCases() {
        if (scamCaseMapper.selectCount(new QueryWrapper<ScamCase>()) == 0) {
            ScamCase c1 = new ScamCase();
            c1.setTitle("冒充公检法诈骗");
            c1.setType("电信诈骗");
            c1.setContent("张先生接到自称公安局的电话，称其涉嫌洗钱犯罪，要求将资金转入'安全账户'进行核查。张先生按对方指示转账50万元后发现被骗。");
            c1.setTips("公检法机关不会通过电话办案，不会要求转账到所谓'安全账户'，遇到此类电话直接挂断并报警。");
            c1.setCreateTime(LocalDateTime.now());
            scamCaseMapper.insert(c1);

            ScamCase c2 = new ScamCase();
            c2.setTitle("刷单返利诈骗");
            c2.setType("网络诈骗");
            c2.setContent("李女士被拉入一个刷单群，前几单确实收到返利，随后对方诱导她做大单，需要充值10万元才能提现，最终本金无法收回。");
            c2.setTips("刷单本就是违法行为，正规平台不会要求先充值再做任务，所有刷单返利都是诈骗！");
            c2.setCreateTime(LocalDateTime.now());
            scamCaseMapper.insert(c2);

            ScamCase c3 = new ScamCase();
            c3.setTitle("杀猪盘诈骗");
            c3.setType("情感诈骗");
            c3.setContent("王女士在网上认识一名'成功人士'，对方嘘寒问暖建立感情后，诱导她在某投资平台投资，先后投入30万元后平台无法访问，'男友'也失联。");
            c3.setTips("网恋需谨慎，不要轻易相信'高富帅'、'成功人士'，更不要跟着对方投资理财，这通常是'杀猪盘'骗局。");
            c3.setCreateTime(LocalDateTime.now());
            scamCaseMapper.insert(c3);

            ScamCase c4 = new ScamCase();
            c4.setTitle("虚假中奖诈骗");
            c4.setType("电信诈骗");
            c4.setContent("陈先生收到'中奖'短信，称其中了100万大奖，需要先交2万元手续费才能领取奖金，他转账后对方消失。");
            c4.setTips("天上不会掉馅饼！正规中奖不会要求先交钱，收到中奖信息要冷静核实，不轻信、不转账。");
            c4.setCreateTime(LocalDateTime.now());
            scamCaseMapper.insert(c4);

            ScamCase c5 = new ScamCase();
            c5.setTitle("虚假投资理财诈骗");
            c5.setType("投资诈骗");
            c5.setContent("赵先生被拉入股票交流群，群内有'老师'推荐下载某投资APP，声称有内幕消息能稳赚。赵先生投入20万元后APP无法打开。");
            c5.setTips("不要轻信荐股群、老师推荐，投资理财要通过正规金融机构，不下载不明投资APP，不向个人账户转账。");
            c5.setCreateTime(LocalDateTime.now());
            scamCaseMapper.insert(c5);

            ScamCase c6 = new ScamCase();
            c6.setTitle("冒充客服退款诈骗");
            c6.setType("网络诈骗");
            c6.setContent("刘女士接到自称淘宝客服的电话，称其购买的商品有质量问题需要退款，要求添加QQ并点击退款链接，输入银行卡信息后被转走5万元。");
            c6.setTips("正规客服不会要求添加QQ/微信处理退款，不会要求输入银行卡密码和验证码，退款应通过官方平台操作。");
            c6.setCreateTime(LocalDateTime.now());
            scamCaseMapper.insert(c6);

            ScamCase c7 = new ScamCase();
            c7.setTitle("虚假贷款诈骗");
            c7.setType("网络诈骗");
            c7.setContent("周先生因急需资金，在网上申请贷款，对方要求先交3000元'保证金'，后又以'流水不足'要求再转1万元，最终贷款没拿到，保证金也打了水漂。");
            c7.setTips("正规贷款不需要先交保证金、手续费，贷款请到银行等正规金融机构办理，不要相信'无抵押、低利息、快速放款'的广告。");
            c7.setCreateTime(LocalDateTime.now());
            scamCaseMapper.insert(c7);
        }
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
                new QueryWrapper<ScamCase>().eq("status", "ACTIVE"));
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
            scamCase.setStatus("PENDING_REVIEW");
            scamCase.setCreateTime(LocalDateTime.now());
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
        CaseAudit audit = caseAuditMapper.selectById(auditId);
        if (audit == null) {
            throw BusinessException.notFound("审核记录不存在");
        }
        if (!"pending".equals(audit.getAuditStatus())) {
            throw BusinessException.badRequest("审核记录已处理");
        }

        // 前置校验关联案例存在，防止孤儿审核记录被假"审批成功"
        if (audit.getCaseId() == null || scamCaseMapper.selectById(audit.getCaseId()) == null) {
            throw BusinessException.notFound("案例不存在");
        }

        // 更新审核记录
        audit.setAuditStatus("approved");
        audit.setAuditUserId(auditUserId);
        audit.setAuditComment(comment);
        audit.setAuditTime(LocalDateTime.now());
        caseAuditMapper.updateById(audit);

        if (audit.getCaseId() != null) {
            // 更新案例内容 + 状态
            ScamCase scamCase = new ScamCase();
            scamCase.setId(audit.getCaseId());
            scamCase.setTitle(audit.getTitle());
            scamCase.setType(audit.getType());
            scamCase.setContent(audit.getContent());
            scamCase.setTips(audit.getTips());
            scamCase.setStatus("ACTIVE");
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
        CaseAudit audit = caseAuditMapper.selectById(auditId);
        if (audit == null) {
            throw BusinessException.notFound("审核记录不存在");
        }
        if (!"pending".equals(audit.getAuditStatus())) {
            throw BusinessException.badRequest("审核记录已处理");
        }

        // 前置校验关联案例存在，防止孤儿审核记录被假"审批拒绝"
        if (audit.getCaseId() == null || scamCaseMapper.selectById(audit.getCaseId()) == null) {
            throw BusinessException.notFound("案例不存在");
        }

        // 更新审核记录
        audit.setAuditStatus("rejected");
        audit.setAuditUserId(auditUserId);
        audit.setAuditComment(comment);
        audit.setAuditTime(LocalDateTime.now());
        caseAuditMapper.updateById(audit);

        // 仅当关联案例当前为 PENDING_REVIEW 时才改动，避免下架已发布内容
        if (audit.getCaseId() != null) {
            ScamCase scamCase = scamCaseMapper.selectById(audit.getCaseId());
            if (scamCase != null && "PENDING_REVIEW".equals(scamCase.getStatus())) {
                scamCase.setStatus("REJECTED");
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
