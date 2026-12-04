package com.afs.module.chat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 发送聊天消息请求
 *
 * @author guanwx
 */
@Data
public class SendMessageDTO {

    /**
     * 会话 ID，为空表示新建会话
     */
    private Long sessionId;

    /** 消息内容，不能为空且长度不超过 4000 字 */
    @NotBlank(message = "消息内容不能为空")
    @Size(max = 4000, message = "内容过长，最多 4000 字")
    private String content;
}
