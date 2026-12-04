package com.afs.util;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.codec.ServerSentEvent;

/**
 * SSE 事件封装与 JSON 序列化共享工具。
 *
 * <p>ChatService 和 AgentChatService 原先各自持有一个私有 sse(String) 包装方法和
 * toJson(Object) 序列化方法，实现完全相同。本类把两处私有逻辑抬升为静态方法，
 * 避免两个 Service 各自维护一份一摸一样的 try/catch 包装。</p>
 *
 * @author guanwx
 */
public final class SseEvents {

    private SseEvents() {
        // 纯静态工具，禁止实例化
    }

    /**
     * 将负载字符串包装为 SSE 事件对象。
     *
     * @param payload 事件负载内容
     * @return SSE 事件对象
     */
    public static ServerSentEvent<String> wrap(String payload) {
        return ServerSentEvent.builder(payload).build();
    }

    /**
     * 将对象序列化为 JSON 字符串。
     *
     * @param value 待序列化的对象
     * @param mapper 调用方注入的 ObjectMapper（两个 Service 各持有一份相同配置的实例）
     * @return JSON 字符串
     * @throws IllegalStateException 序列化失败时抛出
     */
    public static String toJson(Object value, ObjectMapper mapper) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }
}
