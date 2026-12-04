package com.afs.enums;

/**
 * 知识状态枚举
 *
 * @author guanwx
 */
public enum KnowledgeStatus {

    /**
     * 待审核
     */
    PENDING_REVIEW("PENDING_REVIEW", "待审核"),

    /**
     * 已发布
     */
    ACTIVE("ACTIVE", "已发布"),

    /**
     * 已拒绝
     */
    REJECTED("REJECTED", "已拒绝");

    /**
     * 状态编码（存数据库）
     */
    private final String code;

    /**
     * 状态描述（显示用）
     */
    private final String description;

    /**
     * 构造方法
     *
     * @param code 状态编码
     * @param description 状态描述
     */
    KnowledgeStatus(String code, String description) {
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
