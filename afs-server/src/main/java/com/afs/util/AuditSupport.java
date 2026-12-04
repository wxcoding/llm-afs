package com.afs.util;

import com.afs.exception.BusinessException;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import java.time.LocalDateTime;
import java.util.function.Function;

/**
 * 审核流程共享工具：把"查询审核 + 前置校验 + 填充审核字段"三步骨架从
 * KnowledgeService / ScamCaseService 两个各 5 处、结构完全相同的审核方法中抽离。
 *
 * <p>为什么不用泛型模板类（继承基类）：两个 Service 的审核后续步骤差异远大于
 * 骨架——Knowledge approve 有"新增 vs 更新"两分支，ScamCase approve 只有更新；
 * 两边的关联实体字段（knowledgeId / caseId）和向量同步方法名完全不同。
 * 用 {@code protected abstract} 钩子反而让子类理解成本高于收益。
 * 这里选择"骨架工具 + 业务差异留在 Service 内"的折中：
 * 20 行重复骨架 → 2 行工具调用。</p>
 *
 * @author guanwx
 */
public final class AuditSupport {

    private AuditSupport() {
        // 纯静态工具，禁止实例化
    }

    /**
     * 查询审核记录并校验"存在 + 未处理（pending）"。
     *
     * <p>两个 Service 的 approveAudit / rejectAudit 开头完全相同：
     * <pre>
     *     KnowledgeAudit audit = auditMapper.selectById(auditId);
     *     if (audit == null) throw BusinessException.notFound("审核记录不存在");
     *     if (!"pending".equals(audit.getAuditStatus())) throw BusinessException.badRequest("审核记录已处理");
     * </pre>
     * 本方法把这三行收敛为一次调用。</p>
     *
     * @param mapper         MyBatis-Plus Mapper（BaseMapper 的子类）
     * @param auditId        审核记录主键
     * @param statusGetter   审核记录的当前状态取值函数（不同实体的字段名不同）
     * @param <A>            审核实体类型
     * @return 经过"存在 + pending"校验的实体
     */
    public static <A> A requirePendingAudit(BaseMapper<A> mapper, Long auditId,
                                            Function<A, String> statusGetter) {
        A audit = mapper.selectById(auditId);
        if (audit == null) {
            throw BusinessException.notFound("审核记录不存在");
        }
        String currentStatus = statusGetter.apply(audit);
        if (!"pending".equals(currentStatus)) {
            throw BusinessException.badRequest("审核记录已处理");
        }
        return audit;
    }

    /**
     * 填充审核决策字段（状态、审核人、审核意见、审核时间）。
     *
     * <p>两个 Service 审核决策后都执行相同的 4 行赋值：
     * <pre>
     *     audit.setAuditStatus("approved" / "rejected");
     *     audit.setAuditUserId(auditUserId);
     *     audit.setAuditComment(comment);
     *     audit.setAuditTime(LocalDateTime.now());
     * </pre>
     * 本方法通过 4 个 setter 函数注入避免实体类型耦合。调用方接着执行
     * {@code mapper.updateById(audit)} 即可完成持久化。</p>
     *
     * @param audit         审核实体
     * @param auditUserId   审核人 ID
     * @param comment       审核意见（可为空）
     * @param decision      决策状态：{@code "approved"} 或 {@code "rejected"}
     * @param setStatus     setAuditStatus
     * @param setUserId     setAuditUserId
     * @param setComment    setAuditComment
     * @param setTime       setAuditTime
     * @param <A>           审核实体类型
     */
    public static <A> void fillDecision(A audit, Long auditUserId, String comment, String decision,
                                        java.util.function.BiConsumer<A, String> setStatus,
                                        java.util.function.BiConsumer<A, Long> setUserId,
                                        java.util.function.BiConsumer<A, String> setComment,
                                        java.util.function.BiConsumer<A, LocalDateTime> setTime) {
        setStatus.accept(audit, decision);
        setUserId.accept(audit, auditUserId);
        setComment.accept(audit, comment);
        setTime.accept(audit, LocalDateTime.now());
    }
}
