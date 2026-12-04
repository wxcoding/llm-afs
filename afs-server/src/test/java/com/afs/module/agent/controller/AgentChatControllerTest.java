package com.afs.module.agent.controller;

import com.afs.security.AuthInterceptor;
import com.afs.security.ChatRateLimiter;
import com.afs.module.agent.service.AgentChatService;
import com.afs.module.chat.dto.SendMessageDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AgentChatController 单元测试
 *
 * 基于 MockMvc standalone 模式，userId 通过 requestAttr 模拟 AuthInterceptor 写入。
 * 入参校验用例走 MockMvc POST 触发 @Valid 绑定层，合法内容用方法直调验证 Flux 透传。
 */
class AgentChatControllerTest {

    private AgentChatService agentChatService;
    private ChatRateLimiter chatRateLimiter;
    private AgentChatController agentChatController;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        agentChatService = mock(AgentChatService.class);
        chatRateLimiter = mock(ChatRateLimiter.class);
        agentChatController = new AgentChatController(agentChatService, chatRateLimiter);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mockMvc = MockMvcBuilders.standaloneSetup(agentChatController)
                .setValidator(validator)
                .build();
    }

    // ---- 方法直调用例：合法 content，绕过 @Valid 验证 ----

    @Test
    void 正常内容直调透传Flux() {
        SendMessageDTO dto = new SendMessageDTO();
        dto.setSessionId(5L);
        dto.setContent("这是可疑转账描述");
        MockHttpServletRequest httpRequest = new MockHttpServletRequest();
        httpRequest.setAttribute(AuthInterceptor.USER_ID_ATTRIBUTE, 1L);

        Flux<ServerSentEvent<String>> source = Flux.just(ServerSentEvent.builder("{}").build());
        when(agentChatService.analyzeStream(1L, 5L, "这是可疑转账描述")).thenReturn(source);

        Flux<ServerSentEvent<String>> result = agentChatController.analyze(dto, httpRequest);
        StepVerifier.create(result)
                .expectNextMatches(sse -> "{}".equals(sse.data()))
                .verifyComplete();
        verify(agentChatService).analyzeStream(1L, 5L, "这是可疑转账描述");
        verify(chatRateLimiter).acquire(1L);
    }

    // ---- MockMvc POST 用例：走完整的 @Valid 绑定层验证校验拦截 ----

    @Test
    void content为null返回400且不调用agentChatService() throws Exception {
        mockMvc.perform(post("/api/chat/agent/stream")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":5}"))
                .andExpect(status().isBadRequest());

        verify(agentChatService, never()).analyzeStream(anyLong(), anyLong(), any());
        verify(chatRateLimiter, never()).acquire(anyLong());
    }

    @Test
    void content为空字符串返回400且不调用agentChatService() throws Exception {
        mockMvc.perform(post("/api/chat/agent/stream")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":5,\"content\":\"\"}"))
                .andExpect(status().isBadRequest());

        verify(agentChatService, never()).analyzeStream(anyLong(), anyLong(), any());
        verify(chatRateLimiter, never()).acquire(anyLong());
    }

    @Test
    void content为纯空白返回400且不调用agentChatService() throws Exception {
        mockMvc.perform(post("/api/chat/agent/stream")
                        .requestAttr(AuthInterceptor.USER_ID_ATTRIBUTE, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":5,\"content\":\"   \"}"))
                .andExpect(status().isBadRequest());

        verify(agentChatService, never()).analyzeStream(anyLong(), anyLong(), any());
        verify(chatRateLimiter, never()).acquire(anyLong());
    }
}
