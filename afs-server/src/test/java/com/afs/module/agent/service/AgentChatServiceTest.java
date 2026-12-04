package com.afs.module.agent.service;

import com.afs.exception.BusinessException;
import com.afs.metrics.AgentMetrics;
import com.afs.module.agent.tool.RiskAnalysisTools;
import com.afs.module.chat.entity.ChatSession;
import com.afs.module.chat.mapper.ChatMessageMapper;
import com.afs.module.chat.mapper.ChatSessionMapper;
import com.afs.module.knowledge.service.KnowledgeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 深度研判 Agent 单元测试
 */
@ExtendWith(MockitoExtension.class)
class AgentChatServiceTest {

    @Mock
    private ChatModel chatModel;

    @Mock
    private ChatSessionMapper sessionMapper;

    @Mock
    private ChatMessageMapper messageMapper;

    @Mock
    private KnowledgeService knowledgeService;

    private AgentChatService agentChatService;

    @BeforeEach
    void setUp() {
        RiskAnalysisTools tools = new RiskAnalysisTools(knowledgeService, new ObjectMapper());
        agentChatService = new AgentChatService(
                chatModel,
                sessionMapper,
                messageMapper,
                tools,
                knowledgeService,
                new AgentMetrics(new SimpleMeterRegistry()),
                new ObjectMapper());
        ReflectionTestUtils.setField(agentChatService, "maxSteps", 2);
    }

    @Test
    void rejectsChatSessionWhenModeIsNotAgent() {
        ChatSession session = new ChatSession();
        session.setId(9L);
        session.setUserId(1L);
        session.setMode("chat");
        when(sessionMapper.selectById(9L)).thenReturn(session);

        assertThrows(BusinessException.class,
                () -> agentChatService.analyzeStream(1L, 9L, "可疑短信"));
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void rejectsAnalyzeStreamWhenSessionBelongsToOtherUser() {
        // 会话归属用户 2，当前用户 1 越权发起研判
        ChatSession ownedByOther = new ChatSession();
        ownedByOther.setId(5L);
        ownedByOther.setUserId(2L);
        ownedByOther.setMode("agent");
        when(sessionMapper.selectById(5L)).thenReturn(ownedByOther);

        assertThrows(BusinessException.class,
                () -> agentChatService.analyzeStream(1L, 5L, "可疑短信"));

        // 越权时消息不落库、模型不被调用
        verify(messageMapper, never()).insert(any());
        verify(chatModel, never()).call(any(Prompt.class));
    }

    @Test
    void fallsBackToRetrievedDocumentsWhenModelFails() {
        doAnswer(invocation -> {
            ChatSession session = invocation.getArgument(0);
            session.setId(10L);
            return 1;
        }).when(sessionMapper).insert(any(ChatSession.class));
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(chatModel.call(any(Prompt.class))).thenThrow(new RuntimeException("AI down"));
        when(knowledgeService.semanticSearch("安全账户", 3, "knowledge", null))
                .thenReturn(List.of(Map.of("title", "冒充公检法", "content", "不要向安全账户转账")));
        when(knowledgeService.semanticSearch("安全账户", 3, "scamcase", null))
                .thenReturn(List.of());

        List<ServerSentEvent<String>> events = agentChatService
                .analyzeStream(1L, null, "安全账户")
                .collectList()
                .block(Duration.ofSeconds(5));

        String payload = events.stream().map(ServerSentEvent::data).reduce("", String::concat);
        assertTrue(payload.contains("\"degraded\":true"));
        assertTrue(payload.contains("冒充公检法"));
        verify(messageMapper, org.mockito.Mockito.times(2)).insert(any());
    }

    @Test
    void executesToolCallsAndEmitsRiskEvent() {
        doAnswer(invocation -> {
            ChatSession session = invocation.getArgument(0);
            session.setId(11L);
            return 1;
        }).when(sessionMapper).insert(any(ChatSession.class));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        AssistantMessage toolCallMessage = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall(
                        "call-1", "function", "assessRisk", "{\"text\":\"请转入安全账户并告诉我验证码\"}")))
                .build();
        AssistantMessage finalMessage = AssistantMessage.builder()
                .content("风险等级：高危。请立即停止转账。")
                .build();
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(toolCallMessage))))
                .thenReturn(new ChatResponse(List.of(new Generation(finalMessage))));

        List<ServerSentEvent<String>> events = agentChatService
                .analyzeStream(1L, null, "请转入安全账户并告诉我验证码")
                .collectList()
                .block(Duration.ofSeconds(5));

        String payload = events.stream().map(ServerSentEvent::data).reduce("", String::concat);
        assertTrue(payload.contains("\"type\":\"tool_start\""));
        assertTrue(payload.contains("\"type\":\"risk\""));
        assertTrue(payload.contains("风险等级：高危"));
    }
}
