package com.afs.enums;

/**
 * 内容业务状态枚举。
 *
 * <p>Knowledge 和 ScamCase 两个实体共用同一状态机（ACTIVE / PENDING_REVIEW / REJECTED / INACTIVE），
 * 数据库存字符串 code，Java 侧通过本枚举统一引用，避免散落在各模块的硬编码字符串。
 *
 * <p>历史：原 KnowledgeStatus 枚举仅覆盖前三个值，ScamCase 侧及 rag/ingestion 的案例分支直接写字符串。
 * 本枚举覆盖两实体的完整状态集合，KnowledgeStatus 保留用于 knowledge 模块内部，
 * 后续可逐步把 knowledge 侧也迁移到 ContentStatus 以彻底消除双轨。
 *
 * @author guanwx
 */
public enum ContentStatus {

    /** 待审核（新提交、编辑后送审） */
    PENDING_REVIEW("PENDING_REVIEW", "待审核"),

    /** 已发布（管理员直接发布或审核通过） */
    ACTIVE("ACTIVE", "已发布"),

    /** 已拒绝（审核不通过） */
    REJECTED("REJECTED", "已拒绝"),

    /** 已下线（软删除，保留历史数据） */
    INACTIVE("INACTIVE", "已下线");

    private final String code;
    private final String description;

    ContentStatus(String code, String description) {
        this.code = code;
        this.description = description;
    }

    public String getCode() {
        return code;
    }

    public String getDescription() {
        return description;
    }
}
