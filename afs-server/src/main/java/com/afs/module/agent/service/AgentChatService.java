package com.afs.module.agent.service;

import com.afs.exception.BusinessException;
import com.afs.metrics.AgentMetrics;
import com.afs.module.agent.tool.RiskAnalysisTools;
import com.afs.module.chat.entity.ChatMessage;
import com.afs.module.chat.entity.ChatSession;
import com.afs.module.chat.mapper.ChatMessageMapper;
import com.afs.module.chat.mapper.ChatSessionMapper;
import com.afs.module.knowledge.service.KnowledgeService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.FluxSink;
import reactor.core.scheduler.Schedulers;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 深度研判 Agent 服务
 *
 * <p>与快速问答链路完全隔离：使用独立的会话模式（agent）、独立的系统提示词和工具集合，
 * 不修改 {@code ChatService} 的检索与流式逻辑。模型最多进行 {@code agent.max-steps} 轮工具调用，
 * 达到上限后强制收敛；任何异常都降级为“检索摘要”，保证接口始终可返回内容。</p>
 *
 * @author guanwx
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentChatService {

    /** 深度研判会话模式 */
    private static final String MODE_AGENT = "agent";

    /** 参与上下文的历史消息条数 */
    private static final int HISTORY_LIMIT = 10;

    /** 单个 content 事件的最大字符数，避免超长事件被网络分片截断 */
    private static final int CONTENT_CHUNK_SIZE = 120;

    /** 分块之间的间隔，仅用于前端呈现打字机效果，不影响模型调用 */
    private static final long CONTENT_CHUNK_DELAY_MILLIS = 25;

    /** 工具参数在过程事件中的最大展示长度 */
    private static final int ARG_PREVIEW_CHARS = 100;

    /** 研判 Agent 系统提示词 */
    private static final String SYSTEM_PROMPT = """
            你是反诈风险研判助手，负责分析用户贴出的可疑短信、聊天记录、转账要求或来电描述。

            工作方式：
            1. 必须先调用 assessRisk 对用户提供的原文做风险分级；
            2. 根据需要调用 searchScamCase 检索相似案例、调用 searchKnowledge 检索防范知识；
            3. 可以参考 getReportGuide 的结构组织最终报告；
            4. 最多进行 3 轮工具调用，信息足够后立即给出结论，不要反复检索相同内容。

            输出要求：
            - 开头先给出明确的风险等级（高危/中危/低危）和一句结论；
            - 分点说明命中的可疑话术，并解释为什么可疑；
            - 引用相似案例时写明案例标题，只使用工具真实返回的内容，不要编造；
            - 给出可立即执行的处置建议，例如停止转账、保留证据、拨打 96110；
            - 如果工具没有返回相关内容，明确说明“知识库暂无相关内容”；
            - 使用 Markdown 输出，结构清晰，语言通俗。
            """;

    /** 模型客户端 */
    private final ChatModel chatModel;

    /** 会话数据访问 */
    private final ChatSessionMapper sessionMapper;

    /** 消息数据访问 */
    private final ChatMessageMapper messageMapper;

    /** 研判工具集合 */
    private final RiskAnalysisTools tools;

    /** 知识库检索服务，用于降级摘要 */
    private final KnowledgeService knowledgeService;

    /** Agent 指标采集 */
    private final AgentMetrics agentMetrics;

    /** JSON 序列化工具 */
    private final ObjectMapper objectMapper;

    /** 最大工具调用轮数 */
    @Value("${agent.max-steps:3}")
    private int maxSteps;

    /**
     * 执行一次深度研判并以 SSE 返回过程事件和最终报告。
     *
     * <p>会话归属和模式在返回 Flux 之前同步校验，越权或模式不匹配直接返回 4xx。</p>
     *
     * @param userId    用户 ID
     * @param sessionId 会话 ID；为空时新建 agent 会话
     * @param content   用户输入的可疑内容
     * @return SSE 事件流
     */
    public Flux<ServerSentEvent<String>> analyzeStream(Long userId, Long sessionId, String content) {
        ChatSession session = resolveSession(userId, sessionId, content);
        return Flux.create(sink -> Schedulers.boundedElastic().schedule(() -> {
            long start = System.currentTimeMillis();
            String result = "success";
            try {
                sink.next(sse(toJson(Map.of("sessionId", session.getId(), "mode", MODE_AGENT))));

                List<Message> conversation = buildConversation(session.getId(), content);
                saveMessage(session.getId(), "user", content, false);

                String answer = runToolLoop(conversation, sink, session.getId(), userId);
                if (answer == null || answer.isBlank()) {
                    throw new IllegalStateException("模型未返回研判内容");
                }
                emitContent(sink, answer);
                saveMessage(session.getId(), "assistant", answer, false);
            } catch (Exception e) {
                result = "degraded";
                log.warn("深度研判失败，降级为检索摘要", e);
                String fallback = buildFallback(content);
                sink.next(sse(toJson(Map.of("degraded", true))));
                emitContent(sink, fallback);
                saveMessage(session.getId(), "assistant", fallback, true);
            } finally {
                agentMetrics.recordRequest(System.currentTimeMillis() - start, result);
                sink.complete();
            }
        }));
    }

    /**
     * 校验或创建 agent 会话。
     */
    private ChatSession resolveSession(Long userId, Long sessionId, String content) {
        if (sessionId == null) {
            ChatSession session = new ChatSession();
            session.setUserId(userId);
            session.setTitle(content.length() > 20 ? content.substring(0, 20) + "..." : content);
            session.setCreateTime(LocalDateTime.now());
            session.setMode(MODE_AGENT);
            sessionMapper.insert(session);
            return session;
        }
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw BusinessException.notFound("会话不存在");
        }
        if (!Objects.equals(session.getUserId(), userId)) {
            throw BusinessException.forbidden("无权访问该会话");
        }
        if (!MODE_AGENT.equals(session.getMode())) {
            throw BusinessException.badRequest("该会话不是深度研判会话");
        }
        return session;
    }

    /**
     * 构建提示词：系统提示 + 最近历史 + 当前输入。
     *
     * <p>先读取历史再保存当前用户消息，避免当前输入在提示词中重复出现。</p>
     */
    private List<Message> buildConversation(Long sessionId, String content) {
        List<ChatMessage> history = messageMapper.selectList(new QueryWrapper<ChatMessage>()
                .eq("session_id", sessionId)
                .orderByAsc("id"));
        int from = Math.max(0, history.size() - HISTORY_LIMIT);

        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(SYSTEM_PROMPT));
        for (ChatMessage message : history.subList(from, history.size())) {
            if (message.getContent() == null || message.getContent().isBlank()) {
                continue;
            }
            if ("user".equals(message.getRole())) {
                messages.add(new UserMessage(message.getContent()));
            } else if ("assistant".equals(message.getRole())) {
                messages.add(new AssistantMessage(message.getContent()));
            }
        }
        messages.add(new UserMessage(content));
        return messages;
    }

    /**
     * 有界工具调用循环：模型决定调用哪些工具，执行结果回填后继续推理，最多 maxSteps 轮。
     */
    private String runToolLoop(List<Message> initial, FluxSink<ServerSentEvent<String>> sink,
                               Long sessionId, Long userId) {
        ToolCallback[] callbacks = ToolCallbacks.from(tools);
        Map<String, ToolCallback> callbackMap = Arrays.stream(callbacks)
                .collect(Collectors.toMap(callback -> callback.getToolDefinition().name(), callback -> callback));

        ToolCallingChatOptions options = ToolCallingChatOptions.builder()
                .toolCallbacks(callbacks)
                // 关闭框架内部自动执行，由本类显式执行工具，才能控制轮数并推送过程事件
                .internalToolExecutionEnabled(false)
                .build();

        List<Message> conversation = new ArrayList<>(initial);
        int steps = 0;
        int limit = Math.max(1, maxSteps);

        for (int round = 0; round < limit; round++) {
            ChatResponse response = chatModel.call(new Prompt(conversation, options));
            AssistantMessage assistant = response.getResult().getOutput();
            List<AssistantMessage.ToolCall> toolCalls = assistant.getToolCalls();
            if (toolCalls == null || toolCalls.isEmpty()) {
                agentMetrics.recordSteps(steps);
                return assistant.getText();
            }

            steps++;
            conversation.add(assistant);
            List<ToolResponseMessage.ToolResponse> toolResponses = new ArrayList<>();
            for (AssistantMessage.ToolCall toolCall : toolCalls) {
                emitToolStart(sink, toolCall);
                long toolStart = System.currentTimeMillis();
                String toolResult;
                boolean success = true;
                try {
                    ToolCallback callback = callbackMap.get(toolCall.name());
                    if (callback == null) {
                        throw new IllegalArgumentException("未知工具: " + toolCall.name());
                    }
                    toolResult = callback.call(toolCall.arguments());
                } catch (Exception e) {
                    success = false;
                    toolResult = toJson(Map.of("error", "工具执行失败: " + e.getMessage()));
                    log.warn("Agent 工具 {} 执行失败", toolCall.name(), e);
                }
                long elapsed = System.currentTimeMillis() - toolStart;
                agentMetrics.recordTool(toolCall.name(), success, elapsed);
                emitToolResult(sink, toolCall.name(), success, toolResult);
                emitRiskIfPresent(sink, toolCall.name(), success, toolResult);
                // INFO 结构化审计日志：sessionId、userId、工具名、脱敏参数、结果条数、耗时
                log.info("Agent 工具审计 sessionId={} userId={} tool={} success={} argsPreview=\"{}\" resultItems={} elapsedMs={}",
                        sessionId, userId, toolCall.name(), success,
                        truncate(toolCall.arguments(), ARG_PREVIEW_CHARS),
                        countResultItems(toolResult), elapsed);
                toolResponses.add(new ToolResponseMessage.ToolResponse(
                        toolCall.id(), toolCall.name(), toolResult));
            }
            conversation.add(ToolResponseMessage.builder().responses(toolResponses).build());
        }

        // 达到轮数上限：保留工具声明但要求模型不再调用，强制基于已有结果收敛
        conversation.add(new UserMessage(
                "已达到工具调用次数上限，请直接基于以上工具结果输出最终研判报告，不要再调用工具。"));
        ChatResponse finalResponse = chatModel.call(new Prompt(conversation, options));
        agentMetrics.recordSteps(steps);
        return finalResponse.getResult().getOutput().getText();
    }

    /**
     * 推送工具开始事件。
     */
    private void emitToolStart(FluxSink<ServerSentEvent<String>> sink, AssistantMessage.ToolCall toolCall) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "tool_start");
        event.put("tool", toolCall.name());
        event.put("args", truncate(toolCall.arguments(), ARG_PREVIEW_CHARS));
        sink.next(sse(toJson(event)));
    }

    /**
     * 推送工具完成事件，附带结果条数或风险等级摘要。
     */
    private void emitToolResult(FluxSink<ServerSentEvent<String>> sink, String tool,
                                boolean success, String toolResult) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "tool_result");
        event.put("tool", tool);
        event.put("ok", success);
        event.put("summary", summarizeToolResult(toolResult));
        sink.next(sse(toJson(event)));
    }

    /**
     * assessRisk 的结果额外下发 risk 事件，前端可直接渲染风险徽章。
     */
    private void emitRiskIfPresent(FluxSink<ServerSentEvent<String>> sink, String tool,
                                   boolean success, String toolResult) {
        if (!success || !"assessRisk".equals(tool)) {
            return;
        }
        try {
            JsonNode node = objectMapper.readTree(toolResult);
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("type", "risk");
            event.put("level", node.path("level").asText());
            event.put("score", node.path("score").asInt());
            event.put("signals", objectMapper.convertValue(node.path("signals"), List.class));
            sink.next(sse(toJson(event)));
        } catch (Exception e) {
            log.debug("解析风险评估结果失败，跳过 risk 事件", e);
        }
    }

    /**
     * 将工具结果压缩成一句人能看懂的摘要。
     */
    private String summarizeToolResult(String toolResult) {
        try {
            JsonNode node = objectMapper.readTree(toolResult);
            if (node.isArray()) {
                return "返回 " + node.size() + " 条结果";
            }
            if (node.hasNonNull("level")) {
                return "风险等级 " + node.get("level").asText();
            }
            if (node.hasNonNull("error")) {
                return node.get("error").asText();
            }
            return "已完成";
        } catch (Exception e) {
            return "已完成";
        }
    }

    /**
     * 降级摘要：不走模型，直接把检索到的知识/案例整理成可读文本。
     */
    private String buildFallback(String content) {
        try {
            List<Map<String, Object>> knowledge = knowledgeService.semanticSearch(content, 3, "knowledge", null);
            List<Map<String, Object>> cases = knowledgeService.semanticSearch(content, 3, "scamcase", null);

            StringBuilder builder = new StringBuilder("深度研判服务暂时不可用，先为你整理检索到的相关内容：\n\n");
            if (!knowledge.isEmpty()) {
                builder.append("### 相关知识\n");
                for (Map<String, Object> item : knowledge) {
                    builder.append("- ").append(item.get("title")).append("：")
                            .append(truncate(String.valueOf(item.get("content")), 100)).append('\n');
                }
            }
            if (!cases.isEmpty()) {
                builder.append("\n### 相似案例\n");
                for (Map<String, Object> item : cases) {
                    builder.append("- ").append(item.get("title")).append("：")
                            .append(truncate(String.valueOf(item.get("content")), 100)).append('\n');
                }
            }
            if (knowledge.isEmpty() && cases.isEmpty()) {
                builder.append("知识库暂未检索到相关内容，请补充更多细节后重试。\n");
            }
            builder.append("\n如果涉及转账、验证码或陌生链接，请立即停止操作，并拨打 96110 核实。");
            return builder.toString();
        } catch (Exception e) {
            log.warn("深度研判降级检索也失败", e);
            return "深度研判服务暂时不可用，请稍后重试。涉及转账、验证码或陌生链接时，请立即停止操作，并拨打 96110 核实。";
        }
    }

    /**
     * 按固定大小分块推送最终内容，前端可以渐进渲染。
     *
     * <p>模型调用本身是非流式的（工具循环需要完整 tool_calls），这里用小块 + 轻微间隔
     * 模拟打字机效果，不产生额外模型调用，也不改变最终内容。</p>
     */
    private void emitContent(FluxSink<ServerSentEvent<String>> sink, String text) {
        for (int i = 0; i < text.length(); i += CONTENT_CHUNK_SIZE) {
            int end = Math.min(i + CONTENT_CHUNK_SIZE, text.length());
            sink.next(sse(toJson(Map.of("content", text.substring(i, end)))));
            if (end < text.length()) {
                try {
                    Thread.sleep(CONTENT_CHUNK_DELAY_MILLIS);
                } catch (InterruptedException e) {
                    // 客户端断开或线程被中断时停止推送，保留已发送内容
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /**
     * 保存会话消息。
     */
    private void saveMessage(Long sessionId, String role, String content, boolean degraded) {
        if (content == null || content.isEmpty()) {
            return;
        }
        ChatMessage message = new ChatMessage();
        message.setSessionId(sessionId);
        message.setRole(role);
        message.setContent(content);
        message.setDegraded(degraded);
        message.setCreateTime(LocalDateTime.now());
        messageMapper.insert(message);
    }

    /**
     * 包装 SSE 事件。
     */
    private ServerSentEvent<String> sse(String payload) {
        return ServerSentEvent.builder(payload).build();
    }

    /**
     * 序列化为 JSON。
     */
    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    /**
     * 截断过长文本。
     */
    private String truncate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxChars ? text : text.substring(0, maxChars) + "...";
    }

    /**
     * 从工具返回的 JSON 字符串中提取结果条目数。
     * 支持数组（取 size）或含 items/results/list 键的对象（取其 size），解析失败返回 -1。
     */
    private int countResultItems(String json) {
        if (json == null || json.isBlank()) {
            return 0;
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node.isArray()) {
                return node.size();
            }
            if (node.isObject()) {
                for (String key : new String[]{"items", "results", "list", "matches"}) {
                    JsonNode arr = node.get(key);
                    if (arr != null && arr.isArray()) {
                        return arr.size();
                    }
                }
                if (node.has("error")) {
                    return 0;
                }
            }
        } catch (Exception ignored) {
            // 非 JSON 格式或解析失败，返回 -1 表示未知
        }
        return -1;
    }
}
