package com.afs.module.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 聊天会话实体类
 *
 * 对应数据表 chat_session，存储用户的对话会话信息
 *
 * @author guanwx
 */
@Data
@TableName("chat_session")
public class ChatSession {

    /** 会话 ID，自增主键 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属用户 ID */
    private Long userId;

    /** 会话标题 */
    private String title;

    /** 会话创建时间 */
    private LocalDateTime createTime;

    /** 会话模式：chat-快速问答，agent-深度研判 */
    private String mode;

    /** 较早对话的压缩摘要，超过阈值后由系统生成（内部提示词上下文，不返回给前端） */
    @JsonIgnore
    private String contextSummary;

    /** 摘要已覆盖的最后一条消息 ID（内部状态，不返回给前端） */
    @JsonIgnore
    private Long summaryUntilId;
}
