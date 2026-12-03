package com.afs.module.scamcase.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

/**
 * 诈骗案例审核记录实体，对应 case_audit 表
 *
 * @author guanwx
 */
@Data
@TableName("case_audit")
public class CaseAudit {

    /** 主键 ID */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联的案例 ID */
    private Long caseId;

    /** 提交审核的标题 */
    private String title;

    /** 提交审核的案例类型 */
    private String type;

    /** 提交审核的案例内容 */
    private String content;

    /** 提交审核的防范提示 */
    private String tips;

    /** 审核状态：pending-待审核，approved-已通过，rejected-已拒绝 */
    private String auditStatus;

    /** 审核意见 */
    private String auditComment;

    /** 提交人用户 ID */
    private Long submitUserId;

    /** 审核人用户 ID */
    private Long auditUserId;

    /** 提交时间 */
    private LocalDateTime submitTime;

    /** 审核时间 */
    private LocalDateTime auditTime;
}
