package com.afs.module.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 提交知识审核请求
 *
 * @author guanwx
 */
@Data
public class AuditSubmitDTO {

    /**
     * 知识条目 ID，为空表示新增知识
     */
    private Long knowledgeId;

    /** 知识标题 */
    @NotBlank(message = "标题不能为空")
    @Size(max = 100, message = "标题长度不能超过 100 字符")
    private String title;

    /** 知识内容 */
    @NotBlank(message = "内容不能为空")
    @Size(max = 50000, message = "内容长度不能超过 50000 字符")
    private String content;

    /** 知识分类 */
    @Size(max = 50, message = "分类长度不能超过 50 字符")
    private String category;
}
