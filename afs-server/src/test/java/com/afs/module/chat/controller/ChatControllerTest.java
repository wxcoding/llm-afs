package com.afs.module.chat.controller;

import com.afs.exception.BusinessException;
import com.afs.security.AuthInterceptor;
import com.afs.security.ChatRateLimiter;
import com.afs.module.chat.dto.SendMessageDTO;
import com.afs.module.chat.entity.ChatMessage;
import com.afs.module.chat.entity.ChatSession;
import com.afs.module.chat.service.ChatService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * ChatController 单元测试
 *
 * 基于 MockMvc standalone 模式验证 REST 端点的入参传递与响应封装，
 * 流式端点通过方法直调验证 Flux 透传；userId 统一模拟 AuthInterceptor 写入的 request attribute。
 * 入参校验用例通过 MockMvc POST 走完整的 @Valid 绑定层，避免方法直调绕过校验。
 */
class ChatControllerTest {

    private ChatService chatService;
    private ChatRateLimiter chatRateLimiter;
    private ChatController chatController;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        chatService = mock(ChatService.class);
        chatRateLimiter = mock(ChatRateLimiter.class);
        chatController = new ChatController(chatService, chatRateLimiter);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(chatController)
                .setValidator(validator)
                .build();
    }

    // ---- 方法直调用例：合法 content，绕过 @Valid 验证 ----

    @Test
    void 流式发送端点从请求属性取userId并透传Flux() {
        SendMessageDTO dto = new SendMessageDTO();
        dto.setSessionId(5L);
        dto.setContent("你好");
        // 模拟 AuthInterceptor 写入的用户身份
        MockHttpServletRequest httpRequest = new MockHttpServletRequest();
        httpRequest.setAttribute(AuthInterceptor.USER_ID_ATTRIBUTE, 1L);

        Flux<ServerSentEvent<String>> source = Flux.just(ServerSentEvent.builder("{}").build());
        when(chatService.sendMessageStream(1L, 5L, "你好")).thenReturn(source);

        // 控制器返回的 Flux 被 doFinally 包裹但应发出与源相同的元素
        Flux<ServerSentEvent<String>> result = chatController.send(dto, httpRequest);
        StepVerifier.create(result)
                .expectNextMatches(sse -> "{}".equals(sse.data()))
                .verifyComplete();
        verify(chatService).sendMessageStream(1L, 5L, "你好");
        verify(chatRateLimiter).acquire(1L);
    }

    @Test
    void 内容正好4000字正常进入流式处理() {
        String boundaryContent = "a".repeat(4000);
        SendMessageDTO dto = new SendMessageDTO();
        dto.setSessionId(5L);
        dto.setContent(boundaryContent);
        MockHttpServletRequest httpRequest = new MockHttpServletRequest();
        httpRequest.setAttribute(AuthInterceptor.USER_ID_ATTRIBUTE, 1L);
        when(chatService.sendMessageStream(1L, 5L, boundaryContent))
                .thenReturn(Flux.just(ServerSentEvent.builder("{}").build()));

        StepVerifier.create(chatController.send(dto, httpRequest))
                .expectNextCount(1)
                .verifyComplete();
    }

    @Test
    void 限流器抛429时接口返回对应状态码与文案() {
        doThrow(new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁，请稍后再试"))
                .when(chatRateLimiter).acquire(1L);

        SendMessageDTO dto = new SendMessageDTO();
        dto.setSessionId(5L);
        dto.setContent("你好");
        MockHttpServletRequest httpRequest = new MockHttpServletRequest();
        httpRequest.setAttribute(AuthInterceptor.USER_ID_ATTRIBUTE, 1L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> chatController.send(dto, httpRequest));

        assertEquals(429, ex.getStatus().value());
        assertEquals("请求过于频繁，请稍后再试", ex.getMessage());
        verify(chatService, never()).sendMessageStream(anyLong(), anyLong(), any());
    }

    // ---- MockMvc POST 用例：走完整的 @Valid 绑定层验证校验拦截 ----

    @Test
    void 内容超过4000字返回400且不调用chatService() throws Exception {
        String longContent = "a".repeat(4001);
        mockMvc.perform(post("/api/chat/send")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":5,\"content\":\"" + longContent + "\"}"))
                .andExpect(status().isBadRequest());

        verify(chatService, never()).sendMessageStream(anyLong(), anyLong(), any());
        verify(chatRateLimiter, never()).acquire(anyLong());
    }

    @Test
    void content为null返回400且不调用chatService() throws Exception {
        // content 字段缺失即 JSON 反序列化为 null
        mockMvc.perform(post("/api/chat/send")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":5}"))
                .andExpect(status().isBadRequest());

        verify(chatService, never()).sendMessageStream(anyLong(), anyLong(), any());
        verify(chatRateLimiter, never()).acquire(anyLong());
    }

    @Test
    void content为空字符串返回400且不调用chatService() throws Exception {
        mockMvc.perform(post("/api/chat/send")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":5,\"content\":\"\"}"))
                .andExpect(status().isBadRequest());

        verify(chatService, never()).sendMessageStream(anyLong(), anyLong(), any());
        verify(chatRateLimiter, never()).acquire(anyLong());
    }

    @Test
    void content为纯空白返回400且不调用chatService() throws Exception {
        mockMvc.perform(post("/api/chat/send")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":5,\"content\":\"   \"}"))
                .andExpect(status().isBadRequest());

        verify(chatService, never()).sendMessageStream(anyLong(), anyLong(), any());
        verify(chatRateLimiter, never()).acquire(anyLong());
    }

    // ---- 其余 MockMvc 端点测试 ----

    @Test
    void 获取会话列表返回统一成功结果() throws Exception {
        ChatSession session = new ChatSession();
        session.setId(1L);
        session.setTitle("防骗咨询");
        when(chatService.getUserSessions(1L, null)).thenReturn(List.of(session));

        mockMvc.perform(get("/api/chat/sessions").requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].id").value(1))
                .andExpect(jsonPath("$.data[0].title").value("防骗咨询"));
    }

    @Test
    void 获取历史记录传入会话ID与用户ID() throws Exception {
        ChatMessage msg = new ChatMessage();
        msg.setId(10L);
        msg.setRole("user");
        msg.setContent("历史消息");
        when(chatService.getSessionMessages(5L, 1L)).thenReturn(List.of(msg));

        mockMvc.perform(get("/api/chat/history/5").requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].content").value("历史消息"));

        verify(chatService).getSessionMessages(5L, 1L);
    }

    @Test
    void 删除会话端点调用服务层() throws Exception {
        mockMvc.perform(delete("/api/chat/session/5").requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("删除成功"));

        verify(chatService).deleteSession(5L, 1L);
    }

    @Test
    void 重命名会话端点从请求体取标题() throws Exception {
        mockMvc.perform(put("/api/chat/session/5")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 1L)
                        .contentType("application/json")
                        .content("{\"title\":\"新标题\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("重命名成功"));

        verify(chatService).renameSession(5L, 1L, "新标题");
    }
}
