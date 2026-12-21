package com.jobpilot.modules.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobpilot.LambdaCacheSupport;
import com.jobpilot.common.api.ErrorCode;
import com.jobpilot.common.exception.BizException;
import com.jobpilot.common.llm.ChatMessage;
import com.jobpilot.common.llm.LlmClient;
import com.jobpilot.common.llm.StreamChunk;
import com.jobpilot.common.llm.ToolCallDelta;
import com.jobpilot.common.llm.ToolCallingUnsupportedException;
import com.jobpilot.infrastructure.llm.LlmCallLogger;
import com.jobpilot.infrastructure.llm.ProviderClientRegistry;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

/** 模型对话工具调用编排：多轮、上限、降级、日志与只落最终回答。 */
class ChatMessageServiceToolTest {

    @BeforeAll
    static void initLambdaCache() {
        LambdaCacheSupport.init(ChatSession.class);
    }

    private static ChatSession session() {
        ChatSession session = new ChatSession();
        session.setId(1L);
        session.setStatus("IDLE");
        session.setCurrentProviderKey("fake");
        session.setCurrentModel("m");
        return session;
    }

    private static StreamChunk toolChunk(String content, Integer totalTokens, ToolCallDelta... deltas) {
        return new StreamChunk(content, "real-model", totalTokens, null, null, List.of(deltas), null);
    }

    private static ToolCallDelta delta(int index, String id, String name, String arguments) {
        return new ToolCallDelta(index, id, name, arguments);
    }

    private static StreamChunk finalChunk(String content, int totalTokens) {
        return new StreamChunk(content, "real-model", totalTokens, 5, totalTokens - 5, List.of(), "stop");
    }

    private static final class TestTool implements ChatTool {

        private final String name;
        private final boolean fail;
        private int executions;

        private TestTool(String name, boolean fail) {
            this.name = name;
            this.fail = fail;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String label() {
            return "测试";
        }

        @Override
        public String description() {
            return "测试工具";
        }

        @Override
        public Map<String, Object> parameters() {
            return Map.of("type", "object");
        }

        @Override
        public void validate(JsonNode args) {
            if (!args.hasNonNull("q")) {
                throw new ToolArgumentException("q 不能为空");
            }
        }

        @Override
        public JsonNode normalize(JsonNode args) {
            return ChatToolSupport.toNode(Map.of("q", args.path("q").asText().trim()));
        }

        @Override
        public Object execute(JsonNode args) {
            executions++;
            if (fail) {
                throw BizException.of(ErrorCode.NOT_FOUND, "记录不存在");
            }
            return Map.of("echo", args.path("q").asText());
        }
    }

    /** 返回指定长度字符串结果（JSON 长度约为 n + 8），用于验证结果预算。 */
    private static ChatTool sizedTool() {
        return new ChatTool() {
            @Override
            public String name() {
                return "sized_tool";
            }

            @Override
            public String label() {
                return "测试";
            }

            @Override
            public String description() {
                return "返回指定长度的结果";
            }

            @Override
            public Map<String, Object> parameters() {
                return Map.of("type", "object");
            }

            @Override
            public Object execute(JsonNode args) {
                return Map.of("t", "x".repeat(args.path("n").asInt()));
            }
        };
    }

    /** 执行时抛出指定异常的工具，用于验证异常归类与脱敏提示。 */
    private static ChatTool throwingTool(String name, RuntimeException failure) {
        return new ChatTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String label() {
                return "测试";
            }

            @Override
            public String description() {
                return "抛出异常";
            }

            @Override
            public Map<String, Object> parameters() {
                return Map.of("type", "object");
            }

            @Override
            public Object execute(JsonNode args) {
                throw failure;
            }
        };
    }

    private static final class Harness {

        private final ChatSessionMapper sessionMapper = mock(ChatSessionMapper.class);
        private final ChatMessageMapper messageMapper = mock(ChatMessageMapper.class);
        private final ChatSessionService sessionService = mock(ChatSessionService.class);
        private final ProviderClientRegistry registry = mock(ProviderClientRegistry.class);
        private final LlmCallLogger callLogger = mock(LlmCallLogger.class);
        private final LlmClient client = mock(LlmClient.class);
        private final ChatPromptFactory prompts = mock(ChatPromptFactory.class);
        private final ChatMessageService service;
        private final ChatToolRegistry toolRegistry;
        /** 模拟 chat_messages 表：insert 落库，selectList 按时间倒序返回。 */
        private final List<com.jobpilot.modules.chat.entity.ChatMessage> stored = new ArrayList<>();
        private long nextId = 1L;

        private Harness(ChatTool... tools) {
            this(12000, 24000, tools);
        }

        private Harness(int toolResultMaxChars, int toolTotalResultMaxChars, ChatTool... tools) {
            when(sessionService.require(1L)).thenReturn(session());
            when(sessionMapper.update(isNull(), any())).thenReturn(1);
            when(messageMapper.insert(any(com.jobpilot.modules.chat.entity.ChatMessage.class))).thenAnswer(invocation -> {
                com.jobpilot.modules.chat.entity.ChatMessage entity = invocation.getArgument(0);
                entity.setId(nextId++);
                stored.add(entity);
                return 1;
            });
            when(messageMapper.selectList(any())).thenAnswer(invocation -> {
                List<com.jobpilot.modules.chat.entity.ChatMessage> copy = new ArrayList<>(stored);
                java.util.Collections.reverse(copy);
                return copy;
            });
            when(registry.get("fake")).thenReturn(client);
            when(prompts.system(anyBoolean())).thenAnswer(invocation ->
                    Boolean.TRUE.equals(invocation.getArgument(0)) ? "tools-on" : "tools-off");
            this.toolRegistry = new ChatToolRegistry(List.of(tools));
            this.service = new ChatMessageService(sessionMapper, messageMapper, sessionService, registry,
                    callLogger, toolRegistry, prompts, 50, 4, 8, 4, toolResultMaxChars, toolTotalResultMaxChars);
        }

        private List<ChatStreamEvent> run() {
            return service.send(1L, new SendMessageRequest("帮我查一下")).collectList().block();
        }

        private List<com.jobpilot.modules.chat.entity.ChatMessage> inserted() {
            return List.copyOf(stored);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void singleToolCallStreamsStatusAndPersistsOnlyFinalAnswer() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(
                Flux.just(toolChunk("先查一下。", 10, delta(0, "call_1", "test_tool", "{\"q\":\"x\"}"))),
                Flux.just(finalChunk("最终答复", 20)));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).extracting(ChatStreamEvent::type)
                .containsExactly("delta", "tool_start", "tool_end", "delta", "done");
        assertThat(events.get(1).toolLabel()).isEqualTo("测试");
        assertThat(events.stream().filter(e -> "delta".equals(e.type())).map(ChatStreamEvent::content).toList())
                .containsExactly("先查一下。", "最终答复");
        assertThat(tool.executions).isEqualTo(1);
        ChatStreamEvent done = events.get(events.size() - 1);
        assertThat(done.totalTokens()).isEqualTo(30);
        assertThat(done.model()).isEqualTo("real-model");
        List<com.jobpilot.modules.chat.entity.ChatMessage> saved = h.inserted();
        assertThat(saved).extracting(com.jobpilot.modules.chat.entity.ChatMessage::getRole)
                .containsExactly("USER", "ASSISTANT");
        assertThat(saved.get(1).getContent()).isEqualTo("先查一下。最终答复");
        verify(h.callLogger, times(2)).log(eq("CHAT"), eq("fake"), eq("real-model"), any(), any(), any(),
                anyLong(), eq(true), isNull());
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(2)).stream(eq("m"), captor.capture(), anyList());
        List<ChatMessage> secondRequest = captor.getAllValues().get(1);
        assertThat(secondRequest).extracting(ChatMessage::role)
                .containsExactly("system", "user", "assistant", "tool");
        assertThat(secondRequest.get(0).content()).isEqualTo("tools-on");
        assertThat(secondRequest.get(2).toolCalls()).hasSize(1);
        assertThat(secondRequest.get(3).toolCallId()).isEqualTo("call_1");
        assertThat(secondRequest.get(3).content()).contains("echo");
    }

    @Test
    @SuppressWarnings("unchecked")
    void toolFailureIsFedBackToModelAndConversationContinues() {
        TestTool tool = new TestTool("test_tool", true);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(
                Flux.just(toolChunk(null, 10, delta(0, "call_1", "test_tool", "{\"q\":\"x\"}"))),
                Flux.just(finalChunk("抱歉，查询失败。", 20)));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).extracting(ChatStreamEvent::type)
                .containsExactly("tool_start", "tool_error", "delta", "done");
        assertThat(events.get(1).message()).isEqualTo("记录不存在");
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(2)).stream(eq("m"), captor.capture(), anyList());
        ChatMessage toolMessage = captor.getAllValues().get(1).get(3);
        assertThat(toolMessage.role()).isEqualTo("tool");
        assertThat(toolMessage.content()).contains("TOOL_FAILED").contains("记录不存在");
        List<com.jobpilot.modules.chat.entity.ChatMessage> saved = h.inserted();
        assertThat(saved.get(1).getContent()).isEqualTo("抱歉，查询失败。");
    }

    @Test
    @SuppressWarnings("unchecked")
    void duplicateToolCallsInSameRoundUseCacheWithoutSecondExecution() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(
                Flux.just(toolChunk(null, 10,
                        delta(0, "call_1", "test_tool", "{\"q\":\"x\"}"),
                        delta(1, "call_2", "test_tool", "{\"q\":\"x\"}"))),
                Flux.just(finalChunk("完成", 20)));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).extracting(ChatStreamEvent::type)
                .containsExactly("tool_start", "tool_end", "delta", "done");
        assertThat(tool.executions).isEqualTo(1);
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(2)).stream(eq("m"), captor.capture(), anyList());
        List<ChatMessage> secondRequest = captor.getAllValues().get(1);
        assertThat(secondRequest).extracting(ChatMessage::role)
                .containsExactly("system", "user", "assistant", "tool", "tool");
        assertThat(secondRequest.get(4).content()).contains("DUPLICATE_TOOL_CALL");
    }

    @Test
    @SuppressWarnings("unchecked")
    void equivalentToolCallsWithWhitespaceUseCache() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(
                Flux.just(toolChunk(null, 10,
                        delta(0, "call_1", "test_tool", "{\"q\":\"x\"}"),
                        delta(1, "call_2", "test_tool", "{\"q\":\" x \"}"))),
                Flux.just(finalChunk("完成", 20)));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).extracting(ChatStreamEvent::type)
                .containsExactly("tool_start", "tool_end", "delta", "done");
        assertThat(tool.executions).isEqualTo(1);
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(2)).stream(eq("m"), captor.capture(), anyList());
        assertThat(captor.getAllValues().get(1).get(4).content()).contains("DUPLICATE_TOOL_CALL");
    }

    @Test
    @SuppressWarnings("unchecked")
    void oversizedToolResultIsTruncatedInsteadOfFailing() {
        ChatTool huge = new ChatTool() {
            @Override
            public String name() {
                return "huge_tool";
            }

            @Override
            public String label() {
                return "测试";
            }

            @Override
            public String description() {
                return "返回超长结果";
            }

            @Override
            public Map<String, Object> parameters() {
                return Map.of("type", "object");
            }

            @Override
            public Object execute(JsonNode args) {
                return Map.of("text", "x".repeat(20000));
            }
        };
        Harness h = new Harness(huge);
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(
                Flux.just(toolChunk(null, 10, delta(0, "call_1", "huge_tool", "{}"))),
                Flux.just(finalChunk("已基于部分结果回答", 20)));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).extracting(ChatStreamEvent::type)
                .containsExactly("tool_start", "tool_end", "delta", "done");
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(2)).stream(eq("m"), captor.capture(), anyList());
        String toolMessage = captor.getAllValues().get(1).get(3).content();
        assertThat(toolMessage).contains("\"truncated\":true").contains("xxxx").contains("已截断");
        assertThat(toolMessage.length()).isLessThanOrEqualTo(12000);
        assertThat(h.inserted().get(1).getContent()).isEqualTo("已基于部分结果回答");
    }

    @Test
    void perRoundAndTotalCallLimitsForceFinalPlainRound() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        AtomicInteger rounds = new AtomicInteger();
        when(h.client.stream(anyString(), anyList(), anyList())).thenAnswer(invocation -> {
            int round = rounds.incrementAndGet();
            List<ToolCallDelta> deltas = new ArrayList<>();
            for (int index = 0; index < 5; index++) {
                deltas.add(delta(index, "call_" + round + "_" + index, "test_tool",
                        "{\"q\":\"r" + round + "-" + index + "\"}"));
            }
            return Flux.just(new StreamChunk(null, "real-model", 5, 1, 4, deltas, "tool_calls"));
        });
        when(h.client.stream(anyString(), anyList()))
                .thenReturn(Flux.just(finalChunk("达到上限后的回答", 100)));

        List<ChatStreamEvent> events = h.run();

        assertThat(rounds.get()).isEqualTo(2);
        verify(h.client, times(2)).stream(eq("m"), anyList(), anyList());
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(1)).stream(eq("m"), captor.capture());
        List<ChatMessage> forcedRequest = captor.getValue();
        assertThat(forcedRequest.get(0).content()).isEqualTo("tools-off");
        assertThat(forcedRequest.get(forcedRequest.size() - 1).role()).isEqualTo("user");
        assertThat(forcedRequest.get(forcedRequest.size() - 1).content()).contains("上限");
        assertThat(tool.executions).isEqualTo(8);
        assertThat(events.stream().filter(e -> "tool_start".equals(e.type())).count()).isEqualTo(8);
        assertThat(events.stream().filter(e -> "tool_end".equals(e.type())).count()).isEqualTo(8);
        long limitMessages = forcedRequest.stream()
                .filter(message -> "tool".equals(message.role()))
                .filter(message -> message.content().contains("TOOL_CALL_LIMIT"))
                .count();
        assertThat(limitMessages).isEqualTo(2);
        ChatStreamEvent done = events.get(events.size() - 1);
        assertThat(done.type()).isEqualTo("done");
        assertThat(done.totalTokens()).isEqualTo(110);
    }

    @Test
    void fourToolRoundsTriggerForcedFinalWithoutTools() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        AtomicInteger rounds = new AtomicInteger();
        when(h.client.stream(anyString(), anyList(), anyList())).thenAnswer(invocation -> {
            int round = rounds.incrementAndGet();
            return Flux.just(toolChunk(null, 10,
                    delta(0, "call_" + round, "test_tool", "{\"q\":\"r" + round + "\"}")));
        });
        when(h.client.stream(anyString(), anyList()))
                .thenReturn(Flux.just(finalChunk("最终收口", 50)));

        List<ChatStreamEvent> events = h.run();

        assertThat(rounds.get()).isEqualTo(4);
        verify(h.client, times(4)).stream(eq("m"), anyList(), anyList());
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(1)).stream(eq("m"), captor.capture());
        assertThat(captor.getValue().get(0).content()).isEqualTo("tools-off");
        assertThat(tool.executions).isEqualTo(4);
        assertThat(events.get(events.size() - 1).type()).isEqualTo("done");
        assertThat(events.stream().filter(e -> "delta".equals(e.type())).map(ChatStreamEvent::content).toList())
                .containsExactly("最终收口");
    }

    @Test
    void unsupportedToolsFallBackOnceToPlainChat() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList()))
                .thenReturn(Flux.error(new ToolCallingUnsupportedException(400, "当前模型不支持工具调用")));
        when(h.client.stream(anyString(), anyList()))
                .thenReturn(Flux.just(finalChunk("普通回答", 5)));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).extracting(ChatStreamEvent::type)
                .containsExactly("fallback", "delta", "done");
        assertThat(events.get(0).message()).contains("不支持");
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(1)).stream(eq("m"), captor.capture());
        assertThat(captor.getValue()).extracting(ChatMessage::role).containsExactly("system", "user");
        assertThat(captor.getValue().get(0).content()).isEqualTo("tools-off");
        assertThat(tool.executions).isZero();
        List<com.jobpilot.modules.chat.entity.ChatMessage> saved = h.inserted();
        assertThat(saved.get(1).getContent()).isEqualTo("普通回答");
        verify(h.callLogger, times(1)).log(eq("CHAT"), eq("fake"), eq("m"), any(), any(), any(),
                anyLong(), eq(false), eq("当前模型不支持工具调用"));
        verify(h.callLogger, times(1)).log(eq("CHAT"), eq("fake"), eq("real-model"), any(), any(), any(),
                anyLong(), eq(true), isNull());
    }

    @Test
    void errorAfterDeltaDoesNotFallBack() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(Flux.concat(
                Flux.just(toolChunk("半截回答", 3)),
                Flux.error(new ToolCallingUnsupportedException(400, "当前模型不支持工具调用"))));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).extracting(ChatStreamEvent::type).containsExactly("delta", "error");
        verify(h.client, never()).stream(anyString(), anyList());
        verify(h.callLogger, times(1)).log(eq("CHAT"), eq("fake"), any(), any(), any(), any(),
                anyLong(), eq(false), any());
        List<com.jobpilot.modules.chat.entity.ChatMessage> saved = h.inserted();
        assertThat(saved).extracting(com.jobpilot.modules.chat.entity.ChatMessage::getRole)
                .containsExactly("USER");
    }

    @Test
    void emptyFinalAnswerEmitsErrorWithoutSavingAssistant() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(Flux.empty());

        List<ChatStreamEvent> events = h.run();

        assertThat(events).hasSize(1);
        assertThat(events.get(0).type()).isEqualTo("error");
        assertThat(events.get(0).message()).contains("未返回内容");
        List<com.jobpilot.modules.chat.entity.ChatMessage> saved = h.inserted();
        assertThat(saved).extracting(com.jobpilot.modules.chat.entity.ChatMessage::getRole)
                .containsExactly("USER");
    }

    @Test
    void cancellationDuringStreamLogsCurrentRoundOnce() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(Flux.never());

        Disposable subscription = h.service.send(1L, new SendMessageRequest("hi")).subscribe();
        subscription.dispose();

        verify(h.callLogger, times(1)).log(eq("CHAT"), eq("fake"), eq("m"), any(), any(), any(),
                anyLong(), eq(false), eq("客户端取消"));
        verify(h.sessionMapper, atLeast(2)).update(isNull(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void unknownToolAndInvalidArgumentsAreReportedToModel() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(
                Flux.just(toolChunk(null, 10,
                        delta(0, "call_1", "nope_tool", "{}"),
                        delta(1, "call_2", "test_tool", "{}"))),
                Flux.just(finalChunk("无法查询", 20)));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).extracting(ChatStreamEvent::type).containsExactly("delta", "done");
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(2)).stream(eq("m"), captor.capture(), anyList());
        List<ChatMessage> secondRequest = captor.getAllValues().get(1);
        assertThat(secondRequest).extracting(ChatMessage::role)
                .containsExactly("system", "user", "assistant", "tool", "tool");
        assertThat(secondRequest.get(3).content()).contains("UNKNOWN_TOOL").contains("nope_tool");
        assertThat(secondRequest.get(4).content()).contains("INVALID_ARGUMENTS").contains("q 不能为空");
        assertThat(tool.executions).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void toolExceptionsBecomeSanitizedErrors() {
        ChatTool broken = throwingTool("broken_tool", new IllegalStateException("db down"));
        ChatTool blankBiz = throwingTool("blank_tool", BizException.of(ErrorCode.NOT_FOUND, " "));
        Harness h = new Harness(broken, blankBiz);
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(
                Flux.just(toolChunk(null, 10,
                        delta(0, "call_1", "broken_tool", "{}"),
                        delta(1, "call_2", "blank_tool", "{}"))),
                Flux.just(finalChunk("已处理", 20)));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).extracting(ChatStreamEvent::type)
                .containsExactly("tool_start", "tool_error", "tool_start", "tool_error", "delta", "done");
        assertThat(events.get(1).message()).isEqualTo("查询失败，请稍后重试");
        assertThat(events.get(3).message()).isEqualTo("查询失败");
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(2)).stream(eq("m"), captor.capture(), anyList());
        List<ChatMessage> secondRequest = captor.getAllValues().get(1);
        assertThat(secondRequest.get(3).content()).contains("TOOL_FAILED").contains("查询失败，请稍后重试")
                .doesNotContain("db down");
        assertThat(secondRequest.get(4).content()).contains("TOOL_FAILED").contains("查询失败");
    }

    @Test
    @SuppressWarnings("unchecked")
    void totalResultBudgetRejectsFurtherToolCalls() {
        Harness h = new Harness(2000, 2000, sizedTool());
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(
                Flux.just(toolChunk(null, 10,
                        delta(0, "call_1", "sized_tool", "{\"n\":1992}"),
                        delta(1, "call_2", "sized_tool", "{\"n\":10}"))),
                Flux.just(finalChunk("预算内回答", 20)));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).extracting(ChatStreamEvent::type)
                .containsExactly("tool_start", "tool_end", "delta", "done");
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(2)).stream(eq("m"), captor.capture(), anyList());
        List<ChatMessage> secondRequest = captor.getAllValues().get(1);
        assertThat(secondRequest.get(3).content()).hasSize(2000);
        assertThat(secondRequest.get(4).content())
                .contains("RESULT_BUDGET_EXCEEDED").contains("\"truncated\":true");
    }

    @Test
    @SuppressWarnings("unchecked")
    void oversizedAndNormalResultsObserveTotalBudget() {
        Harness h = new Harness(2000, 3000, sizedTool());
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(
                Flux.just(toolChunk(null, 10,
                        delta(0, "call_1", "sized_tool", "{\"n\":2500}"),
                        delta(1, "call_2", "sized_tool", "{\"n\":2600}"),
                        delta(2, "call_3", "sized_tool", "{\"n\":1492}"))),
                Flux.just(finalChunk("按预算回答", 20)));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).extracting(ChatStreamEvent::type)
                .containsExactly("tool_start", "tool_end", "tool_start", "tool_error", "tool_start", "tool_error",
                        "delta", "done");
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client, times(2)).stream(eq("m"), captor.capture(), anyList());
        List<ChatMessage> secondRequest = captor.getAllValues().get(1);
        assertThat(secondRequest.get(3).content()).contains("\"truncated\":true");
        assertThat(secondRequest.get(4).content()).contains("RESULT_BUDGET_EXCEEDED");
        assertThat(secondRequest.get(5).content()).contains("RESULT_BUDGET_EXCEEDED");
    }

    @Test
    void synchronousStreamFailureEmitsErrorEventAndLogsFailure() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList()))
                .thenThrow(new IllegalStateException("sync boom"));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).hasSize(1);
        assertThat(events.get(0).type()).isEqualTo("error");
        assertThat(events.get(0).message()).isEqualTo("sync boom");
        verify(h.callLogger, times(1)).log(eq("CHAT"), eq("fake"), eq("m"), any(), any(), any(),
                anyLong(), eq(false), eq("sync boom"));
        assertThat(h.inserted()).extracting(com.jobpilot.modules.chat.entity.ChatMessage::getRole)
                .containsExactly("USER");
    }

    @Test
    void streamErrorWithoutMessageUsesDefaultErrorText() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList())).thenReturn(Flux.error(new RuntimeException()));

        List<ChatStreamEvent> events = h.run();

        assertThat(events).hasSize(1);
        assertThat(events.get(0).type()).isEqualTo("error");
        assertThat(events.get(0).message()).isEqualTo("模型调用失败");
    }

    @Test
    void doneUsesRequestedModelWhenUpstreamOmitsModel() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        when(h.client.stream(anyString(), anyList(), anyList()))
                .thenReturn(Flux.just(new StreamChunk("你好", null, 7)));

        List<ChatStreamEvent> events = h.run();

        ChatStreamEvent done = events.get(events.size() - 1);
        assertThat(done.type()).isEqualTo("done");
        assertThat(done.model()).isEqualTo("m");
        verify(h.callLogger, times(1)).log(eq("CHAT"), eq("fake"), eq("m"), any(), any(), any(),
                anyLong(), eq(true), isNull());
    }

    @Test
    @SuppressWarnings("unchecked")
    void historyKeepsCompletedAssistantRoundInOrder() {
        TestTool tool = new TestTool("test_tool", false);
        Harness h = new Harness(tool);
        com.jobpilot.modules.chat.entity.ChatMessage oldUser = new com.jobpilot.modules.chat.entity.ChatMessage();
        oldUser.setRole("USER");
        oldUser.setContent("上一轮问题");
        com.jobpilot.modules.chat.entity.ChatMessage oldAssistant =
                new com.jobpilot.modules.chat.entity.ChatMessage();
        oldAssistant.setRole("ASSISTANT");
        oldAssistant.setContent("上一轮回答");
        h.stored.add(oldUser);
        h.stored.add(oldAssistant);
        when(h.client.stream(anyString(), anyList(), anyList()))
                .thenReturn(Flux.just(finalChunk("新回答", 10)));

        h.run();

        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(h.client).stream(eq("m"), captor.capture(), anyList());
        assertThat(captor.getValue()).extracting(ChatMessage::role)
                .containsExactly("system", "user", "assistant", "user");
        assertThat(captor.getValue().get(2).content()).isEqualTo("上一轮回答");
    }
}
