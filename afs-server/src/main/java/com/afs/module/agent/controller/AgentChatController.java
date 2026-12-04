package com.afs.module.agent.controller;

import com.afs.module.agent.service.AgentChatService;
import com.afs.module.chat.dto.SendMessageDTO;
import com.afs.security.AuthInterceptor;
import com.afs.security.ChatRateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * 深度研判 Agent 控制器
 *
 * <p>与快速问答接口分开：{@code /api/chat/agent/stream} 只处理可疑内容的工具调用研判，
 * 不影响 {@code /api/chat/send} 的原有链路。</p>
 *
 * @author guanwx
 */
@Tag(name = "深度研判", description = "基于工具调用的反诈风险研判，独立于快速问答链路")
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/chat")
@CrossOrigin
public class AgentChatController {

    /** 深度研判服务 */
    private final AgentChatService agentChatService;

    /** 单机内存限流器（与 ChatController 共用同一 Bean） */
    private final ChatRateLimiter chatRateLimiter;

    /**
     * 执行深度研判并以 SSE 返回过程和结果。
     *
     * @param request     请求体（会话 ID 与可疑内容）
     * @param httpRequest HTTP 请求对象，用于获取登录用户 ID
     * @return SSE 事件流
     */
    @Operation(summary = "深度研判", description = "对可疑短信、聊天记录或转账描述做多步工具调用分析")
    @PostMapping(value = "/agent/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> analyze(@Valid @RequestBody SendMessageDTO request,
                                                 HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute(AuthInterceptor.USER_ID_ATTRIBUTE);
        String content = request.getContent();
        chatRateLimiter.acquire(userId);
        try {
            return agentChatService.analyzeStream(userId, request.getSessionId(), content)
                    .doFinally(signal -> chatRateLimiter.release(userId));
        } catch (RuntimeException e) {
            chatRateLimiter.release(userId);
            throw e;
        }
    }
}
