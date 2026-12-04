package com.afs.module.chat.service;

import com.afs.exception.BusinessException;
import com.afs.metrics.RagMetrics;
import com.afs.module.chat.entity.ChatMessage;
import com.afs.module.chat.entity.ChatSession;
import com.afs.module.chat.mapper.ChatMessageMapper;
import com.afs.module.chat.mapper.ChatSessionMapper;
import com.afs.module.rag.context.RagContextBuilder;
import com.afs.module.rag.search.RagSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ChatService 单元测试
 *
 * 覆盖流式对话（正常输出、空块过滤、RAG 降级、AI 异常降级、空流兜底）、
 * 会话管理（新建/列表/删除/重命名）、消息历史与会话归属校验等业务分支。
 */
class ChatServiceTest {

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private ChatClient chatClient;
    private ChatClient.ChatClientRequestSpec requestSpec;
    private ChatClient.StreamResponseSpec streamSpec;
    private RagSearchService ragSearchService;
    private RagContextBuilder ragContextBuilder;
    private ChatService chatService;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        chatClient = mock(ChatClient.class);
        requestSpec = mock(ChatClient.ChatClientRequestSpec.class);
        streamSpec = mock(ChatClient.StreamResponseSpec.class);
        ragSearchService = mock(RagSearchService.class);
        ragContextBuilder = mock(RagContextBuilder.class);
        chatService = new ChatService(sessionMapper, messageMapper, chatClient,
                ragSearchService, ragContextBuilder, new ObjectMapper(),
                new RagMetrics(new SimpleMeterRegistry()));
        // 直接 new 出来的实例不会注入 @Value，检索超时需手动赋值，否则超时为 0 会立即降级
        ReflectionTestUtils.setField(chatService, "ragSearchTimeoutSeconds", 10L);
        // 上下文压缩参数与 application.yml 默认值保持一致
        ReflectionTestUtils.setField(chatService, "contextWindow", 10);
        ReflectionTestUtils.setField(chatService, "contextThreshold", 14);
        ReflectionTestUtils.setField(chatService, "summaryMaxChars", 600);
    }

    // 打桩 ChatClient 调用链，返回指定的 AI 响应流
    private void stubChatClient(Flux<ChatResponse> responses) {
        when(chatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.messages(anyList())).thenReturn(requestSpec);
        when(requestSpec.stream()).thenReturn(streamSpec);
        when(streamSpec.chatResponse()).thenReturn(responses);
    }

    private static ChatResponse chunk(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    // 拼接流中所有 content 事件的文本
    private static String joinContent(List<ServerSentEvent<String>> events) {
        StringBuilder sb = new StringBuilder();
        for (ServerSentEvent<String> event : events) {
            String data = event.data();
            if (data != null && data.startsWith("{\"content\"")) {
                sb.append(data.replaceAll(".*\"content\":\"", "").replaceAll("\"}", ""));
            }
        }
        return sb.toString();
    }

    // 历史打桩：默认无历史消息
    private void stubEmptyHistory() {
        when(messageMapper.selectList(any())).thenReturn(new ArrayList<>());
    }

    @Test
    void 新建会话时自动插入会话并截断标题() {
        // 模拟 MyBatis-Plus 插入后回填主键
        when(sessionMapper.insert(any(ChatSession.class))).thenAnswer(inv -> {
            ChatSession s = inv.getArgument(0);
            s.setId(99L);
            return 1;
        });
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(new ArrayList<>());
        stubEmptyHistory();
        stubChatClient(Flux.just(chunk("你好")));

        String longContent = "这是一个非常非常非常长的用户输入内容用于测试标题自动截断";
        List<ServerSentEvent<String>> events = chatService
                .sendMessageStream(1L, null, longContent)
                .collectList().block();

        // 校验插入的会话：标题截断为前20字符加省略号
        ArgumentCaptor<ChatSession> sessionCaptor = ArgumentCaptor.forClass(ChatSession.class);
        verify(sessionMapper).insert(sessionCaptor.capture());
        ChatSession saved = sessionCaptor.getValue();
        assertEquals(1L, saved.getUserId());
        assertEquals(23, saved.getTitle().length());
        assertTrue(saved.getTitle().endsWith("..."));

        // 头部事件应携带回填后的会话ID，并标记无可引用来源
        assertTrue(events.get(0).data().contains("\"sessionId\":99"));
        assertTrue(events.get(0).data().contains("\"noEvidence\":true"));
    }

    @Test
    void 正常流式输出多个块并拼接且空块被过滤() {
        when(sessionMapper.selectById(5L)).thenReturn(ownedSession(5L, 2L));
        List<Map<String, Object>> sources = new ArrayList<>();
        sources.add(Map.of("content", "防骗知识", "title", "常识", "source", "知识库"));
        when(ragSearchService.searchWithMetadata("如何防骗", 5)).thenReturn(sources);
        when(ragContextBuilder.buildContext(sources)).thenReturn("CTX");
        stubEmptyHistory();
        // 第二个块为空串、第三个块无生成结果，均应被过滤
        ChatResponse emptyResult = new ChatResponse(new ArrayList<>());
        stubChatClient(Flux.just(chunk("你好"), chunk(""), emptyResult, chunk("世界")));

        List<ServerSentEvent<String>> events = chatService
                .sendMessageStream(2L, 5L, "如何防骗")
                .collectList().block();

        // 头部两个事件：sessionId + sources，之后是内容块
        assertTrue(events.get(0).data().contains("\"sessionId\":5"));
        assertTrue(events.get(0).data().contains("\"noEvidence\":false"));
        assertTrue(events.get(1).data().contains("\"sources\""));
        assertEquals(4, events.size());
        assertEquals("你好世界", joinContent(events));

        // 用户消息与助手回复各入库一次，助手消息带 sources JSON
        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, times(2)).insert(msgCaptor.capture());
        ChatMessage assistantMsg = msgCaptor.getAllValues().get(1);
        assertEquals("assistant", assistantMsg.getRole());
        assertEquals("你好世界", assistantMsg.getContent());
        assertTrue(assistantMsg.getSources().contains("防骗知识"));
    }

    @Test
    void RAG检索失败时降级为纯AI对话且不发送sources事件() {
        when(sessionMapper.selectById(7L)).thenReturn(ownedSession(7L, 1L));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5)))
                .thenThrow(new IllegalStateException("RAG 检索失败"));
        stubEmptyHistory();
        stubChatClient(Flux.just(chunk("通用回答")));

        List<ServerSentEvent<String>> events = chatService
                .sendMessageStream(1L, 7L, "随便聊聊")
                .collectList().block();

        // 仅有 sessionId 头事件 + 一个内容块
        assertEquals(2, events.size());
        assertTrue(events.get(0).data().contains("\"sessionId\":7"));
        assertTrue(events.get(0).data().contains("\"noEvidence\":true"));
        assertEquals("通用回答", joinContent(events));
    }

    @Test
    void AI流为空时返回兜底降级文案() {
        when(sessionMapper.selectById(8L)).thenReturn(ownedSession(8L, 1L));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(new ArrayList<>());
        stubEmptyHistory();
        stubChatClient(Flux.empty());

        List<ServerSentEvent<String>> events = chatService
                .sendMessageStream(1L, 8L, "你好")
                .collectList().block();

        String content = joinContent(events);
        assertEquals("抱歉，本次未能生成回答，请稍后重试。如遇诈骗，请立即拨打 96110。", content);

        // 兜底文案也应作为助手消息入库
        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, times(2)).insert(msgCaptor.capture());
        assertEquals(content, msgCaptor.getAllValues().get(1).getContent());
    }

    @Test
    void AI调用异常时返回降级文案并入库() {
        when(sessionMapper.selectById(9L)).thenReturn(ownedSession(9L, 1L));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(new ArrayList<>());
        stubEmptyHistory();
        stubChatClient(Flux.error(new RuntimeException("AI 服务不可用")));

        List<ServerSentEvent<String>> events = chatService
                .sendMessageStream(1L, 9L, "电信诈骗怎么办")
                .collectList().block();

        // 无达标来源时只返回通用故障提示
        String content = joinContent(events);
        assertTrue(content.contains("本次未能生成回答"));

        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, times(2)).insert(msgCaptor.capture());
        ChatMessage assistantMsg = msgCaptor.getAllValues().get(1);
        assertEquals("assistant", assistantMsg.getRole());
        assertNull(assistantMsg.getSources());
    }

    @Test
    void AI调用异常时若有达标来源则摘录知识库原文并保存来源() {
        when(sessionMapper.selectById(11L)).thenReturn(ownedSession(11L, 1L));
        List<Map<String, Object>> sources = List.of(
                Map.of("content", "公检法机关不会通过电话办案，不存在所谓的安全账户。",
                        "title", "冒充公检法诈骗", "source", "知识库",
                        "type", "knowledge", "score", 0.9));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(sources);
        when(ragContextBuilder.buildContext(sources)).thenReturn("CTX");
        stubEmptyHistory();
        stubChatClient(Flux.error(new RuntimeException("AI 服务不可用")));

        List<ServerSentEvent<String>> events = chatService
                .sendMessageStream(1L, 11L, "冒充公检法怎么识破")
                .collectList().block();

        String content = joinContent(events);
        assertTrue(content.contains("以下内容直接摘自知识库原文"));
        assertTrue(content.contains("公检法机关不会通过电话办案"));

        // 事件顺序：sessionId 头事件 → degraded → sources → 内容块
        assertTrue(events.get(1).data().contains("\"degraded\":true"));
        assertTrue(events.get(2).data().contains("\"sources\""));

        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, times(2)).insert(msgCaptor.capture());
        ChatMessage assistantMsg = msgCaptor.getAllValues().get(1);
        assertTrue(assistantMsg.getDegraded());
        assertTrue(assistantMsg.getSources().contains("冒充公检法诈骗"));
    }

    @Test
    void 摘录正文自带标题时不重复输出标题() {
        when(sessionMapper.selectById(12L)).thenReturn(ownedSession(12L, 1L));
        List<Map<String, Object>> sources = List.of(
                Map.of("content", "【防诈骗通用提示】\n1. 凡是自称公检法要求汇款的，都是诈骗\n2. 凡是让你汇款到安全账户的，都是诈骗",
                        "title", "防诈骗通用提示", "source", "知识库",
                        "type", "knowledge", "score", 0.9));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(sources);
        when(ragContextBuilder.buildContext(sources)).thenReturn("CTX");
        stubEmptyHistory();
        stubChatClient(Flux.error(new RuntimeException("AI 服务不可用")));

        List<ServerSentEvent<String>> events = chatService
                .sendMessageStream(1L, 12L, "怎么防诈骗")
                .collectList().block();

        String content = joinContent(events);
        // 标题只出现一次，且列表换行没有被压平
        assertEquals(1, content.split("【防诈骗通用提示】", -1).length - 1);
        assertTrue(content.contains("1. 凡是自称公检法要求汇款的"));
        // 换行在 JSON 中为转义后的 \n，验证换行未被压平
        assertTrue(content.contains("\\n2. 凡是让你汇款到安全账户的"));
    }

    @Test
    void 请求构建阶段异常时同样走降级路径() {
        when(sessionMapper.selectById(10L)).thenReturn(ownedSession(10L, 1L));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(new ArrayList<>());
        stubEmptyHistory();
        // chatClient.prompt() 直接抛异常，验证外层 catch 降级
        when(chatClient.prompt()).thenThrow(new IllegalStateException("构建失败"));

        List<ServerSentEvent<String>> events = chatService
                .sendMessageStream(1L, 10L, "网络诈骗有哪些")
                .collectList().block();

        // 无达标来源时只返回通用故障提示
        assertTrue(joinContent(events).contains("本次未能生成回答"));
    }

    @Test
    void 构建消息历史时按正序转换并跳过空内容() {
        when(sessionMapper.selectById(11L)).thenReturn(ownedSession(11L, 1L));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(new ArrayList<>());
        // mapper 按 ID 正序返回历史（含一条空内容消息）
        ChatMessage m1 = history("user", "提问1");
        ChatMessage m2 = history("assistant", "回复1");
        ChatMessage m3 = history("user", null);
        ChatMessage m4 = history("assistant", "回复2");
        when(messageMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(m1, m2, m3, m4)));
        stubChatClient(Flux.just(chunk("ok")));

        chatService.sendMessageStream(1L, 11L, "最新问题").collectList().block();

        // 捕获传给 AI 的消息列表：历史被反转为正序，空内容被跳过，最后是增强后的用户消息
        ArgumentCaptor<List<Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(requestSpec).messages(captor.capture());
        List<Message> messages = captor.getValue();
        assertEquals(4, messages.size());
        assertInstanceOf(UserMessage.class, messages.get(0));
        assertEquals("提问1", messages.get(0).getText());
        assertInstanceOf(AssistantMessage.class, messages.get(1));
        assertEquals("回复1", messages.get(1).getText());
        assertInstanceOf(AssistantMessage.class, messages.get(2));
        assertEquals("回复2", messages.get(2).getText());
        // 无可信 RAG 上下文时附加安全约束，同时保留原始问题
        assertTrue(messages.get(3).getText().contains("用户问题：最新问题"));
    }

    @Test
    void 有RAG上下文时用户消息被增强包装() {
        when(sessionMapper.selectById(12L)).thenReturn(ownedSession(12L, 1L));
        List<Map<String, Object>> sources = new ArrayList<>();
        sources.add(Map.of("content", "防骗知识"));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(sources);
        when(ragContextBuilder.buildContext(sources)).thenReturn("CTX-CONTENT");
        stubEmptyHistory();
        stubChatClient(Flux.just(chunk("ok")));

        chatService.sendMessageStream(1L, 12L, "原始问题").collectList().block();

        ArgumentCaptor<List<Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(requestSpec).messages(captor.capture());
        List<Message> messages = captor.getValue();
        Message last = messages.get(messages.size() - 1);
        assertInstanceOf(UserMessage.class, last);
        assertTrue(last.getText().contains("CTX-CONTENT"));
        assertTrue(last.getText().contains("原始问题"));
    }

    @Test
    void 无可信检索来源时提示模型标明未核验并提供反诈安全建议() {
        when(sessionMapper.selectById(12L)).thenReturn(ownedSession(12L, 1L));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(new ArrayList<>());
        stubEmptyHistory();
        stubChatClient(Flux.just(chunk("谨慎核实")));

        chatService.sendMessageStream(1L, 12L, "对方要求我提供验证码")
                .collectList().block();

        ArgumentCaptor<List<Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(requestSpec).messages(captor.capture());
        String prompt = captor.getValue().get(0).getText();
        assertTrue(prompt.contains("没有检索到可信的本地知识库资料"));
        assertTrue(prompt.contains("不得伪造来源"));
        assertTrue(prompt.contains("拨打 96110"));
        assertTrue(prompt.contains("对方要求我提供验证码"));
    }

    @Test
    void 流式接口使用StepVerifier验证事件序列() {
        when(sessionMapper.selectById(13L)).thenReturn(ownedSession(13L, 1L));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(new ArrayList<>());
        stubEmptyHistory();
        stubChatClient(Flux.just(chunk("块1"), chunk("块2")));

        StepVerifier.create(chatService.sendMessageStream(1L, 13L, "问题"))
                .expectNextMatches(e -> e.data().contains("\"sessionId\":13"))
                .expectNextCount(2)
                .verifyComplete();
    }

    @Test
    void 客户端取消时保存已生成的部分回答() {
        when(sessionMapper.selectById(14L)).thenReturn(ownedSession(14L, 1L));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(new ArrayList<>());
        stubEmptyHistory();
        // 先产出一块内容，然后永远挂起，模拟生成中途被客户端取消
        stubChatClient(Flux.just(chunk("部分回答")).concatWith(Flux.never()));

        StepVerifier.create(chatService.sendMessageStream(1L, 14L, "问题"))
                .expectNextMatches(e -> e.data().contains("\"sessionId\":14"))
                .expectNextMatches(e -> e.data().contains("部分回答"))
                .thenCancel()
                .verify();

        // 用户消息 + 助手部分回答，各入库一次
        ArgumentCaptor<ChatMessage> msgCaptor = ArgumentCaptor.forClass(ChatMessage.class);
        verify(messageMapper, times(2)).insert(msgCaptor.capture());
        ChatMessage assistantMsg = msgCaptor.getAllValues().get(1);
        assertEquals("assistant", assistantMsg.getRole());
        assertEquals("部分回答", assistantMsg.getContent());
    }

    @Test
    void 获取用户会话列表按时间倒序() {
        ChatSession s = new ChatSession();
        s.setId(1L);
        when(sessionMapper.selectList(any())).thenReturn(List.of(s));

        List<ChatSession> result = chatService.getUserSessions(1L, null);

        assertEquals(1, result.size());
        assertEquals(1L, result.get(0).getId());
    }

    @Test
    void 获取本人会话消息成功() {
        ChatSession session = ownedSession(5L, 1L);
        when(sessionMapper.selectById(5L)).thenReturn(session);
        ChatMessage msg = history("user", "你好");
        when(messageMapper.selectList(any())).thenReturn(List.of(msg));

        List<ChatMessage> result = chatService.getSessionMessages(5L, 1L);

        assertEquals(1, result.size());
        assertEquals("你好", result.get(0).getContent());
    }

    @Test
    void 会话不存在时抛NotFound异常() {
        when(sessionMapper.selectById(5L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> chatService.getSessionMessages(5L, 1L));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
        assertEquals("会话不存在", ex.getMessage());
    }

    @Test
    void 访问他人会话时抛Forbidden异常() {
        // 会话归属用户2，当前用户1越权访问
        when(sessionMapper.selectById(5L)).thenReturn(ownedSession(5L, 2L));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> chatService.getSessionMessages(5L, 1L));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
    }

    @Test
    void 向他人会话发送消息被拒绝且不入库() {
        // 会话归属用户2，当前用户1试图追加消息
        when(sessionMapper.selectById(5L)).thenReturn(ownedSession(5L, 2L));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> chatService.sendMessageStream(1L, 5L, "越权消息"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        verify(messageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void 向不存在的会话发送消息抛NotFound且不入库() {
        when(sessionMapper.selectById(5L)).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> chatService.sendMessageStream(1L, 5L, "消息"));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
        verify(messageMapper, never()).insert(any(ChatMessage.class));
    }

    @Test
    void 删除本人会话时级联删除消息() {
        when(sessionMapper.selectById(5L)).thenReturn(ownedSession(5L, 1L));

        chatService.deleteSession(5L, 1L);

        verify(messageMapper).delete(any());
        verify(sessionMapper).deleteById(5L);
    }

    @Test
    void 删除他人会话被拒绝且不执行删除() {
        when(sessionMapper.selectById(5L)).thenReturn(ownedSession(5L, 2L));

        assertThrows(BusinessException.class, () -> chatService.deleteSession(5L, 1L));
        verify(messageMapper, never()).delete(any());
        verify(sessionMapper, never()).deleteById(5L);
    }

    @Test
    void 重命名会话成功并去除首尾空格() {
        ChatSession session = ownedSession(5L, 1L);
        when(sessionMapper.selectById(5L)).thenReturn(session);

        chatService.renameSession(5L, 1L, "  新标题  ");

        assertEquals("新标题", session.getTitle());
        verify(sessionMapper).updateById(session);
    }

    @Test
    void 重命名会话标题超过50字时截断() {
        ChatSession session = ownedSession(5L, 1L);
        when(sessionMapper.selectById(5L)).thenReturn(session);
        String longTitle = "标".repeat(60);

        chatService.renameSession(5L, 1L, longTitle);

        assertEquals(50, session.getTitle().length());
        verify(sessionMapper).updateById(session);
    }

    @Test
    void 重命名空标题或null标题时抛BadRequest() {
        when(sessionMapper.selectById(5L)).thenReturn(ownedSession(5L, 1L));

        BusinessException ex1 = assertThrows(BusinessException.class,
                () -> chatService.renameSession(5L, 1L, "   "));
        assertEquals(HttpStatus.BAD_REQUEST, ex1.getStatus());

        BusinessException ex2 = assertThrows(BusinessException.class,
                () -> chatService.renameSession(5L, 1L, null));
        assertEquals(HttpStatus.BAD_REQUEST, ex2.getStatus());

        verify(sessionMapper, never()).updateById(any());
    }

    @Test
    void 历史超过阈值时压缩较早消息并保留最近窗口() {
        when(sessionMapper.selectById(20L)).thenReturn(ownedSession(20L, 1L));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(new ArrayList<>());
        when(messageMapper.selectList(any())).thenReturn(longHistory(15));
        ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
        when(requestSpec.user(anyString())).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(callSpec);
        when(callSpec.content()).thenReturn("前期对话摘要");
        stubChatClient(Flux.just(chunk("ok")));

        chatService.sendMessageStream(1L, 20L, "最新问题").collectList().block();

        ArgumentCaptor<List<Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(requestSpec).messages(captor.capture());
        List<Message> messages = captor.getValue();
        // 摘要系统消息 + 最近 10 条历史 + 当前问题
        assertEquals(12, messages.size());
        assertInstanceOf(SystemMessage.class, messages.get(0));
        assertTrue(messages.get(0).getText().contains("前期对话摘要"));
        // 第 1~5 条被压缩，最近窗口从第 6 条开始
        assertEquals("消息6", messages.get(1).getText());
        assertTrue(messages.get(11).getText().contains("最新问题"));

        // 摘要与边界写回会话，下次只加载边界之后的消息
        ArgumentCaptor<ChatSession> sessionCaptor = ArgumentCaptor.forClass(ChatSession.class);
        verify(sessionMapper).updateById(sessionCaptor.capture());
        assertEquals(5L, sessionCaptor.getValue().getSummaryUntilId());
        assertEquals("前期对话摘要", sessionCaptor.getValue().getContextSummary());
    }

    @Test
    void 压缩失败时退回最近窗口且不影响回答() {
        when(sessionMapper.selectById(21L)).thenReturn(ownedSession(21L, 1L));
        when(ragSearchService.searchWithMetadata(anyString(), eq(5))).thenReturn(new ArrayList<>());
        when(messageMapper.selectList(any())).thenReturn(longHistory(15));
        ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
        when(requestSpec.user(anyString())).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(callSpec);
        when(callSpec.content()).thenThrow(new IllegalStateException("摘要服务不可用"));
        stubChatClient(Flux.just(chunk("仍然回答")));

        List<ServerSentEvent<String>> events = chatService
                .sendMessageStream(1L, 21L, "最新问题").collectList().block();

        assertTrue(joinContent(events).contains("仍然回答"));
        ArgumentCaptor<List<Message>> captor = ArgumentCaptor.forClass(List.class);
        verify(requestSpec).messages(captor.capture());
        List<Message> messages = captor.getValue();
        // 压缩失败时不注入摘要，只保留最近 10 条 + 当前问题
        assertEquals(11, messages.size());
        assertFalse(messages.get(0) instanceof SystemMessage);
        // 边界未推进，后续请求会再次尝试压缩
        verify(sessionMapper, never()).updateById(any(ChatSession.class));
    }

    private static ChatMessage history(String role, String content) {
        ChatMessage msg = new ChatMessage();
        msg.setRole(role);
        msg.setContent(content);
        return msg;
    }

    // 构造指定条数的历史消息，ID 从 1 递增
    private static List<ChatMessage> longHistory(int count) {
        List<ChatMessage> messages = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            ChatMessage msg = history(i % 2 == 1 ? "user" : "assistant", "消息" + i);
            msg.setId((long) i);
            messages.add(msg);
        }
        return messages;
    }

    private static ChatSession ownedSession(Long id, Long userId) {
        ChatSession session = new ChatSession();
        session.setId(id);
        session.setUserId(userId);
        return session;
    }
}
