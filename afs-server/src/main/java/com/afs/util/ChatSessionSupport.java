package com.afs.util;

import com.afs.exception.BusinessException;
import com.afs.module.chat.entity.ChatMessage;
import com.afs.module.chat.entity.ChatSession;
import com.afs.module.chat.mapper.ChatSessionMapper;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 聊天会话共享工具：标题截断、归属校验、历史消息到 Spring AI Message 的映射。
 *
 * <p>ChatService 和 AgentChatService 两处私有方法实现完全相同：
 * <ul>
 *   <li>{@code content.length() > 20 ? content.substring(0, 20) + "..." : content}</li>
 *   <li>selectById → null check → userId 比对</li>
 *   <li>ChatMessage 循环 → UserMessage / AssistantMessage 构造</li>
 * </ul>
 * 本类把三处公共逻辑抬升为静态方法，两边 Service 直接调用。
 *
 * <p>AgentChatService 在校验完会话归属后还额外校验 mode（agent vs chat），
 * 该差异留在 AgentChatService 自己的 resolveSession 内，不在本类处理。</p>
 *
 * @author guanwx
 */
public final class ChatSessionSupport {

    private ChatSessionSupport() {
        // 纯静态工具，禁止实例化
    }

    /** 新建会话自动生成标题时截取的最大字符数。超过则截断并追加 "..."。 */
    private static final int TITLE_MAX_CHARS = 20;

    /**
     * 新建会话的默认标题生成。
     *
     * <p>取用户输入前 20 个字符作为标题，超过则截断加 "..."；输入为空时返回空串。</p>
     *
     * @param content 用户输入内容
     * @return 截断后的标题
     */
    public static String truncateTitle(String content) {
        if (content == null || content.isEmpty()) {
            return "";
        }
        return content.length() > TITLE_MAX_CHARS
                ? content.substring(0, TITLE_MAX_CHARS) + "..."
                : content;
    }

    /**
     * 校验会话存在且属于当前用户，防止水平越权访问他人会话。
     *
     * @param mapper    ChatSessionMapper
     * @param sessionId 会话 ID
     * @param userId    当前登录用户 ID
     * @return 经过校验的会话实体
     * @throws BusinessException 不存在或归属不匹配时抛 4xx
     */
    public static ChatSession requireOwnedSession(ChatSessionMapper mapper, Long sessionId, Long userId) {
        if (sessionId == null) {
            throw BusinessException.notFound("会话不存在");
        }
        ChatSession session = mapper.selectById(sessionId);
        if (session == null) {
            throw BusinessException.notFound("会话不存在");
        }
        if (!Objects.equals(session.getUserId(), userId)) {
            throw BusinessException.forbidden("无权访问该会话");
        }
        return session;
    }

    /**
     * 将 ChatMessage 列表映射为 Spring AI Message 列表（仅含 user / assistant 两种角色）。
     *
     * <p>空消息自动跳过；system 消息需由调用方在返回列表头部自行 {@code add(new SystemMessage(...))}。
     * 历史消息的顺序由传入的 {@code history} 保证（调用方应按 ID 或时间升序查询）。</p>
     *
     * @param history 历史 ChatMessage 列表
     * @return Spring AI Message 列表
     */
    public static List<Message> toSpringAiMessages(List<ChatMessage> history) {
        List<Message> messages = new ArrayList<>();
        if (history == null) {
            return messages;
        }
        for (ChatMessage msg : history) {
            if (msg.getContent() == null || msg.getContent().isBlank()) {
                continue;
            }
            if ("user".equals(msg.getRole())) {
                messages.add(new UserMessage(msg.getContent()));
            } else if ("assistant".equals(msg.getRole())) {
                messages.add(new AssistantMessage(msg.getContent()));
            }
            // 其他角色（如 system）跳过，由调用方自己注入
        }
        return messages;
    }
}
