package com.jobpilot.modules.chat.service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.jobpilot.common.api.ErrorCode;
import com.jobpilot.common.exception.BizException;
import com.jobpilot.common.llm.ChatMessage;
import com.jobpilot.common.llm.LlmClient;
import com.jobpilot.common.llm.StreamChunk;
import com.jobpilot.common.llm.ToolCall;
import com.jobpilot.common.llm.ToolCallAccumulator;
import com.jobpilot.common.llm.ToolCallingUnsupportedException;
import com.jobpilot.common.web.TraceIdFilter;
import com.jobpilot.infrastructure.llm.LlmCallLogger;
import com.jobpilot.infrastructure.llm.ProviderClientRegistry;
import com.jobpilot.modules.chat.dto.ChatMessageResponse;
import com.jobpilot.modules.chat.dto.ChatStreamEvent;
import com.jobpilot.modules.chat.dto.SendMessageRequest;
import com.jobpilot.modules.chat.entity.ChatSession;
import com.jobpilot.modules.chat.mapper.ChatMessageMapper;
import com.jobpilot.modules.chat.mapper.ChatSessionMapper;
import com.jobpilot.modules.chat.prompt.ChatPromptFactory;
import com.jobpilot.modules.chat.tool.ChatTool;
import com.jobpilot.modules.chat.tool.ChatToolRegistry;
import com.jobpilot.modules.chat.tool.ChatToolSupport;
import com.jobpilot.modules.chat.tool.ToolArgumentException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.SignalType;
import reactor.core.scheduler.Schedulers;

/**
 * 消息与流式对话（FRX.5 / FRX.8 / FRX.9）。
 *
 * <p>并发守卫用「条件更新」原子抢占 PROCESSING，避免两个请求同时通过状态检查；
 * 流结束后落 ASSISTANT 消息并释放为 IDLE，失败则回 IDLE 并推送 error 事件。
 *
 * <p>1.30.0：支持只读业务工具调用（最多 4 轮 / 8 次 / 单轮 4 个），工具轨迹只存在内存中，
 * 模型不支持工具时自动降级为普通对话；每轮模型调用各写一条 llm_call_logs。
 */
@Service
public class ChatMessageService {

    private static final Logger log = LoggerFactory.getLogger(ChatMessageService.class);

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final ChatSessionService sessionService;
    private final ProviderClientRegistry registry;
    private final LlmCallLogger callLogger;
    private final ChatToolRegistry toolRegistry;
    private final ChatPromptFactory promptFactory;
    private final int maxHistory;
    private final int maxToolRounds;
    private final int maxToolCalls;
    private final int maxToolCallsPerRound;
    private final int toolResultMaxChars;
    private final int toolTotalResultMaxChars;

    public ChatMessageService(ChatSessionMapper sessionMapper, ChatMessageMapper messageMapper,
                              ChatSessionService sessionService, ProviderClientRegistry registry,
                              LlmCallLogger callLogger, ChatToolRegistry toolRegistry,
                              ChatPromptFactory promptFactory,
                              @Value("${app.llm.max-history-messages:50}") int maxHistory,
                              @Value("${app.chat.max-tool-rounds:4}") int maxToolRounds,
                              @Value("${app.chat.max-tool-calls:8}") int maxToolCalls,
                              @Value("${app.chat.max-tool-calls-per-round:4}") int maxToolCallsPerRound,
                              @Value("${app.chat.tool-result-max-chars:12000}") int toolResultMaxChars,
                              @Value("${app.chat.tool-total-result-max-chars:24000}") int toolTotalResultMaxChars) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.sessionService = sessionService;
        this.registry = registry;
        this.callLogger = callLogger;
        this.toolRegistry = toolRegistry;
        this.promptFactory = promptFactory;
        this.maxHistory = maxHistory;
        this.maxToolRounds = maxToolRounds;
        this.maxToolCalls = maxToolCalls;
        this.maxToolCallsPerRound = maxToolCallsPerRound;
        this.toolResultMaxChars = toolResultMaxChars;
        this.toolTotalResultMaxChars = toolTotalResultMaxChars;
    }

    /** 按时间正序返回全部消息。 */
    public List<ChatMessageResponse> list(Long sessionId) {
        sessionService.require(sessionId);
        return messageMapper.selectList(Wrappers.<com.jobpilot.modules.chat.entity.ChatMessage>lambdaQuery()
                        .eq(com.jobpilot.modules.chat.entity.ChatMessage::getSessionId, sessionId)
                        .orderByAsc(com.jobpilot.modules.chat.entity.ChatMessage::getId))
                .stream().map(ChatMessageResponse::from).toList();
    }

    /** 发送消息并返回 SSE 事件流；状态冲突在返回 Flux 前以业务异常抛出（409 JSON）。 */
    public Flux<ChatStreamEvent> send(Long sessionId, SendMessageRequest request) {
        ChatSession session = sessionService.require(sessionId);
        if (!claim(sessionId)) {
            ChatSession latest = sessionService.require(sessionId);
            throw BizException.of("LOCKED".equals(latest.getStatus())
                    ? ErrorCode.SESSION_LOCKED : ErrorCode.SESSION_SWITCH_FORBIDDEN);
        }
        String providerKey = session.getCurrentProviderKey();
        String model = session.getCurrentModel();
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        try {
            save(sessionId, "USER", request.content(), null, null, traceId);
            List<ChatMessage> history = history(sessionId);
            LlmClient client = registry.get(providerKey);
            List<ChatMessage> working = new ArrayList<>(history.size() + 1);
            working.add(ChatMessage.system(promptFactory.system(true)));
            working.addAll(history);
            ChatRun run = new ChatRun(sessionId, providerKey, model, traceId, client, working);
            return runRound(run)
                    .concatWith(Flux.defer(() -> finish(run)))
                    .onErrorResume(ex -> Mono.fromCallable(() -> {
                        release(sessionId);
                        log.warn("会话 {} 流式对话失败: {}", sessionId, ex.getMessage());
                        return ChatStreamEvent.error(ErrorCode.INTERNAL_ERROR.code(),
                                ex.getMessage() == null ? "模型调用失败" : ex.getMessage());
                    }).subscribeOn(Schedulers.boundedElastic()).flux())
                    // 客户端取消不会进入 onErrorResume，仅在这种情况下兜底释放并记录进行中的模型轮次
                    .doFinally(signal -> {
                        if (signal == SignalType.CANCEL) {
                            release(sessionId);
                            Round round = run.currentRound;
                            if (round != null && !round.logged) {
                                logRound(run, round, false, "客户端取消");
                            }
                        }
                    });
        } catch (RuntimeException ex) {
            release(sessionId);
            throw ex;
        }
    }

    /** 执行一轮模型调用；工具调用完成后递归进入下一轮，直到最终回答或上限收口。 */
    private Flux<ChatStreamEvent> runRound(ChatRun run) {
        return Flux.defer(() -> {
            Round round = new Round(run.providerKey, run.model, System.nanoTime());
            run.currentRound = round;
            boolean withTools = run.toolsEnabled;
            List<ChatMessage> request = List.copyOf(run.working);
            Flux<StreamChunk> upstream;
            try {
                upstream = withTools
                        ? run.client.stream(run.model, request, toolRegistry.definitions())
                        : run.client.stream(run.model, request);
            } catch (RuntimeException ex) {
                return handleRoundError(run, round, withTools, ex);
            }
            ToolCallAccumulator accumulator = new ToolCallAccumulator();
            Flux<ChatStreamEvent> stream = upstream
                    .<ChatStreamEvent>handle((chunk, sink) -> {
                        capture(run, round, chunk, withTools, accumulator);
                        if (chunk.content() != null) {
                            sink.next(ChatStreamEvent.delta(chunk.content()));
                        }
                    })
                    .onErrorResume(ex -> handleRoundError(run, round, withTools, ex));
            return stream.concatWith(Flux.defer(() -> afterRound(run, round, withTools, accumulator)));
        });
    }

    private void capture(ChatRun run, Round round, StreamChunk chunk, boolean withTools,
                         ToolCallAccumulator accumulator) {
        if (chunk.model() != null) {
            round.model = chunk.model();
            run.actualModel = chunk.model();
        }
        if (chunk.totalTokens() != null) {
            round.totalTokens = chunk.totalTokens();
        }
        if (chunk.promptTokens() != null) {
            round.promptTokens = chunk.promptTokens();
        }
        if (chunk.completionTokens() != null) {
            round.completionTokens = chunk.completionTokens();
        }
        if (withTools && chunk.toolCalls() != null) {
            chunk.toolCalls().forEach(accumulator::add);
        }
        if (chunk.content() != null) {
            round.content.append(chunk.content());
            run.answer.append(chunk.content());
            run.emittedAnyDelta = true;
        }
    }

    /** 本轮正常结束：记录成功日志；有工具调用则执行工具并继续，否则返回空表示已是最终回答。 */
    private Flux<ChatStreamEvent> afterRound(ChatRun run, Round round, boolean withTools,
                                             ToolCallAccumulator accumulator) {
        // 降级路径已在错误处理里直接接续普通对话轮次，不再消费失败轮的状态
        if (round.superseded) {
            return Flux.empty();
        }
        logRound(run, round, true, null);
        List<ToolCall> toolCalls = withTools ? accumulator.build() : List.of();
        if (toolCalls.isEmpty()) {
            return Flux.empty();
        }
        run.toolRounds++;
        // 无前置说明文本时 content 传 null（而非空串），兼容更严格的 OpenAI 实现
        String preface = round.content.length() == 0 ? null : round.content.toString();
        run.working.add(ChatMessage.assistantToolCalls(toolCalls, preface));
        Flux<ChatStreamEvent> toolFlux = Flux.empty();
        for (int index = 0; index < toolCalls.size(); index++) {
            toolFlux = toolFlux.concatWith(executeToolCall(run, toolCalls.get(index), index));
        }
        return toolFlux.concatWith(Flux.defer(() -> {
            if (run.toolRounds >= maxToolRounds || run.toolCalls >= maxToolCalls) {
                forceFinal(run);
            }
            return runRound(run);
        }));
    }

    private void forceFinal(ChatRun run) {
        run.setToolsEnabled(false);
        run.working.add(ChatMessage.user("工具调用已达上限，请仅根据已获取数据回答，不要虚构未查询的数据。"));
    }

    /** 先校验参数、重复调用与预算，再发 tool_start 并在 boundedElastic 上执行只读工具。 */
    private Flux<ChatStreamEvent> executeToolCall(ChatRun run, ToolCall call, int indexInRound) {
        return Flux.defer(() -> {
            if (indexInRound >= maxToolCallsPerRound || run.toolCalls >= maxToolCalls) {
                run.working.add(ChatMessage.tool(call.id(),
                        ChatToolSupport.errorJson("TOOL_CALL_LIMIT", "工具调用次数已达上限")));
                return Flux.empty();
            }
            ChatTool tool = toolRegistry.find(call.name());
            if (tool == null) {
                run.working.add(ChatMessage.tool(call.id(),
                        ChatToolSupport.errorJson("UNKNOWN_TOOL", "未知工具: " + call.name())));
                return Flux.empty();
            }
            JsonNode args;
            try {
                args = ChatToolSupport.parseArguments(call.arguments());
                tool.validate(args);
            } catch (ToolArgumentException ex) {
                run.working.add(ChatMessage.tool(call.id(),
                        ChatToolSupport.errorJson("INVALID_ARGUMENTS", ex.getMessage())));
                return Flux.empty();
            }
            String cacheKey = tool.name() + "|" + ChatToolSupport.canonical(tool.normalize(args));
            if (run.successCache.containsKey(cacheKey)) {
                run.working.add(ChatMessage.tool(call.id(), ChatToolSupport.errorJson(
                        "DUPLICATE_TOOL_CALL", "该查询已执行过，请基于已有结果回答或更换参数")));
                return Flux.empty();
            }
            if (run.totalResultChars >= toolTotalResultMaxChars) {
                run.working.add(ChatMessage.tool(call.id(), ChatToolSupport.truncatedErrorJson(
                        "RESULT_BUDGET_EXCEEDED", "本次查询结果总量已达上限，请基于已有结果回答")));
                return Flux.empty();
            }
            run.toolCalls++;
            String label = tool.label();
            return Flux.concat(
                    Flux.just(ChatStreamEvent.toolStart(label)),
                    Mono.fromCallable(() -> executeTool(run, tool, args, cacheKey))
                            .subscribeOn(Schedulers.boundedElastic())
                            .flatMapMany(outcome -> {
                                run.working.add(ChatMessage.tool(call.id(), outcome.messageJson()));
                                return Flux.just(outcome.success()
                                        ? ChatStreamEvent.toolEnd(label)
                                        : ChatStreamEvent.toolError(label, outcome.userMessage()));
                            }));
        });
    }

    private ToolOutcome executeTool(ChatRun run, ChatTool tool, JsonNode args, String cacheKey) {
        try {
            Object result = tool.execute(args);
            String json = ChatToolSupport.toJson(result);
            if (json.length() > toolResultMaxChars) {
                // 单条详情类工具无法通过参数收窄，超长时保留前部内容并标注 truncated，避免持续失败
                String truncated = ChatToolSupport.truncatedJson(json, toolResultMaxChars);
                if (run.totalResultChars + truncated.length() > toolTotalResultMaxChars) {
                    String message = "本次查询结果总量已达上限，请基于已有结果回答";
                    return new ToolOutcome(false,
                            ChatToolSupport.truncatedErrorJson("RESULT_BUDGET_EXCEEDED", message), message);
                }
                run.totalResultChars += truncated.length();
                run.successCache.put(cacheKey, truncated);
                return new ToolOutcome(true, truncated, null);
            }
            if (run.totalResultChars + json.length() > toolTotalResultMaxChars) {
                String message = "本次查询结果总量已达上限，请基于已有结果回答";
                return new ToolOutcome(false,
                        ChatToolSupport.truncatedErrorJson("RESULT_BUDGET_EXCEEDED", message), message);
            }
            run.totalResultChars += json.length();
            run.successCache.put(cacheKey, json);
            return new ToolOutcome(true, json, null);
        } catch (BizException ex) {
            String message = ex.getMessage() == null || ex.getMessage().isBlank() ? "查询失败" : ex.getMessage();
            return new ToolOutcome(false, ChatToolSupport.errorJson("TOOL_FAILED", message), message);
        } catch (Exception ex) {
            log.warn("对话工具 {} 执行失败: {}", tool.name(), ex.getMessage());
            String message = "查询失败，请稍后重试";
            return new ToolOutcome(false, ChatToolSupport.errorJson("TOOL_FAILED", message), message);
        }
    }

    /**
     * 轮次错误：只有首轮、未输出文本、未执行工具且属于「不支持工具调用」时降级一次；
     * 其余错误记录当前轮失败日志并向上抛出。
     */
    private Flux<ChatStreamEvent> handleRoundError(ChatRun run, Round round, boolean withTools, Throwable ex) {
        if (ex instanceof ToolCallingUnsupportedException && withTools && !run.fallbackUsed
                && run.toolRounds == 0 && !run.emittedAnyDelta && run.toolCalls == 0) {
            logRound(run, round, false, "当前模型不支持工具调用");
            round.superseded = true;
            run.fallbackUsed = true;
            run.setToolsEnabled(false);
            return Flux.concat(
                    Flux.just(ChatStreamEvent.fallback("当前模型暂不支持读取业务数据，已自动改用普通对话回答。")),
                    runRound(run));
        }
        logRound(run, round, false, ex.getMessage());
        return Flux.error(ex);
    }

    /** 所有模型轮次结束：落最终 ASSISTANT 并释放会话；空回答不落库并报错。 */
    private Flux<ChatStreamEvent> finish(ChatRun run) {
        return Flux.defer(() -> {
            String text = run.answer.toString();
            if (text.isBlank()) {
                release(run.sessionId);
                return Flux.just(ChatStreamEvent.error(ErrorCode.INTERNAL_ERROR.code(), "模型未返回内容，请重试"));
            }
            return Mono.fromCallable(() -> {
                String actualModel = run.actualModel == null ? run.model : run.actualModel;
                com.jobpilot.modules.chat.entity.ChatMessage saved = save(run.sessionId, "ASSISTANT", text,
                        run.providerKey, actualModel, run.traceId);
                // 先释放再发 done：客户端收到 done 后立刻再发不会被误判 409
                release(run.sessionId);
                return ChatStreamEvent.done(saved.getId(), run.providerKey, actualModel, run.totalTokens);
            }).subscribeOn(Schedulers.boundedElastic()).flux();
        });
    }

    private void logRound(ChatRun run, Round round, boolean success, String error) {
        if (round.logged) {
            return;
        }
        round.logged = true;
        callLogger.log("CHAT", round.providerKey, round.model, round.promptTokens, round.completionTokens,
                round.totalTokens, elapsed(round.startNanos), success, error);
        if (round.totalTokens != null) {
            run.totalTokens = run.totalTokens == null ? round.totalTokens : run.totalTokens + round.totalTokens;
        }
    }

    /** 原子抢占：仅 IDLE → PROCESSING 成功。 */
    private boolean claim(Long sessionId) {
        return sessionMapper.update(null, Wrappers.<ChatSession>lambdaUpdate()
                .eq(ChatSession::getId, sessionId)
                .eq(ChatSession::getStatus, "IDLE")
                .set(ChatSession::getStatus, "PROCESSING")
                .set(ChatSession::getUpdatedAt, OffsetDateTime.now())) > 0;
    }

    /** 释放回 IDLE（只从 PROCESSING 释放，幂等）。 */
    private void release(Long sessionId) {
        sessionMapper.update(null, Wrappers.<ChatSession>lambdaUpdate()
                .eq(ChatSession::getId, sessionId)
                .eq(ChatSession::getStatus, "PROCESSING")
                .set(ChatSession::getStatus, "IDLE")
                .set(ChatSession::getUpdatedAt, OffsetDateTime.now()));
    }

    private com.jobpilot.modules.chat.entity.ChatMessage save(Long sessionId, String role, String content,
                                                              String providerKey, String model, String traceId) {
        com.jobpilot.modules.chat.entity.ChatMessage entity = new com.jobpilot.modules.chat.entity.ChatMessage();
        entity.setUserId(1L);
        entity.setSessionId(sessionId);
        entity.setRole(role);
        entity.setContent(content);
        entity.setLlmProvider(providerKey);
        entity.setLlmModel(model);
        entity.setTraceId(traceId);
        messageMapper.insert(entity);
        return entity;
    }

    /** 组装上下文：最近 N 条消息（含刚写入的 USER 消息），按时间正序。 */
    private List<ChatMessage> history(Long sessionId) {
        List<com.jobpilot.modules.chat.entity.ChatMessage> recent = new ArrayList<>(messageMapper.selectList(
                Wrappers.<com.jobpilot.modules.chat.entity.ChatMessage>lambdaQuery()
                        .eq(com.jobpilot.modules.chat.entity.ChatMessage::getSessionId, sessionId)
                        .orderByDesc(com.jobpilot.modules.chat.entity.ChatMessage::getId)
                        .last("LIMIT " + maxHistory)));
        List<ChatMessage> messages = new ArrayList<>(recent.size());
        Collections.reverse(recent);
        for (int index = 0; index < recent.size(); index++) {
            com.jobpilot.modules.chat.entity.ChatMessage entity = recent.get(index);
            // 按条数截断可能从 ASSISTANT 开始，丢掉不完整的半轮
            if (index == 0 && !"USER".equals(entity.getRole())) {
                continue;
            }
            messages.add("USER".equals(entity.getRole())
                    ? ChatMessage.user(entity.getContent())
                    : ChatMessage.assistant(entity.getContent()));
        }
        return messages;
    }

    private static long elapsed(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /** 单次用户消息的运行态，全部放在局部对象中避免并发会话串状态。 */
    private final class ChatRun {
        private final Long sessionId;
        private final String providerKey;
        private final String model;
        private final String traceId;
        private final LlmClient client;
        private final List<ChatMessage> working;
        private final StringBuilder answer = new StringBuilder();
        private final Map<String, String> successCache = new HashMap<>();
        private int toolRounds;
        private int toolCalls;
        private int totalResultChars;
        private Integer totalTokens;
        private String actualModel;
        private boolean emittedAnyDelta;
        private boolean toolsEnabled = true;
        private boolean fallbackUsed;
        private Round currentRound;

        private ChatRun(Long sessionId, String providerKey, String model, String traceId,
                        LlmClient client, List<ChatMessage> working) {
            this.sessionId = sessionId;
            this.providerKey = providerKey;
            this.model = model;
            this.traceId = traceId;
            this.client = client;
            this.working = working;
        }

        private void setToolsEnabled(boolean enabled) {
            this.toolsEnabled = enabled;
            if (!working.isEmpty() && "system".equals(working.get(0).role())) {
                working.set(0, ChatMessage.system(promptFactory.system(enabled)));
            }
        }
    }

    private static final class Round {
        private final String providerKey;
        private String model;
        private final long startNanos;
        private final StringBuilder content = new StringBuilder();
        private Integer totalTokens;
        private Integer promptTokens;
        private Integer completionTokens;
        private boolean logged;
        private boolean superseded;

        private Round(String providerKey, String model, long startNanos) {
            this.providerKey = providerKey;
            this.model = model;
            this.startNanos = startNanos;
        }
    }

    private record ToolOutcome(boolean success, String messageJson, String userMessage) {
    }
}
