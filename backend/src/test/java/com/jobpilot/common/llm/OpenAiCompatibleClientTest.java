package com.jobpilot.common.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleClientTest {

    private static HttpServer server;
    private static String baseUrl;
    private static final AtomicReference<String> LAST_BODY = new AtomicReference<>();
    private static final AtomicReference<String> LAST_AUTH = new AtomicReference<>();

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            LAST_BODY.set(body);
            LAST_AUTH.set(exchange.getRequestHeaders().getFirst("Authorization"));
            if (body.contains("\"stream\":true")) {
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
                exchange.sendResponseHeaders(200, 0);
                try (OutputStream out = exchange.getResponseBody()) {
                    write(out, "data: {\"model\":\"real-model\",\"choices\":[{\"delta\":{\"content\":\"你\"}}]}\n\n");
                    write(out, "data: {\"model\":\"real-model\",\"choices\":[{\"delta\":{\"content\":\"好\"}}]}\n\n");
                    write(out, "data: {\"model\":\"real-model\",\"choices\":[],\"usage\":{\"total_tokens\":7}}\n\n");
                    write(out, "data: [DONE]\n\n");
                }
                return;
            }
            respond(exchange, 200, """
                    {"model":"real-model","choices":[{"message":{"content":"你好"}}],
                     "usage":{"prompt_tokens":3,"completion_tokens":2,"total_tokens":5}}
                    """);
        });
        server.createContext("/v1/models", exchange ->
                respond(exchange, 200, "{\"data\":[{\"id\":\"Qwen3.8-27B\"},{\"id\":\"other\"}]}"));
        server.createContext("/v1/nodone/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                write(out, "data: {\"choices\":[{\"delta\":{\"content\":\"残\"}}]}\n\n");
            }
        });
        server.createContext("/v1/errorframe/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                write(out, "data: {\"error\":{\"message\":\"secret-internal\"}}\n\n");
            }
        });
        server.createContext("/v1/tools/chat/completions", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            LAST_BODY.set(body);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                write(out, "data: {\"model\":\"real-model\",\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"list_resumes\",\"arguments\":\"{\\\"page\\\":\"}}]}}]}\n\n");
                write(out, "data: {\"model\":\"real-model\",\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"1}\"}}]}}]}\n\n");
                write(out, "data: {\"model\":\"real-model\",\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n");
                write(out, "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2,\"total_tokens\":12}}\n\n");
                write(out, "data: [DONE]\n\n");
            }
        });
        server.createContext("/v1/toolresp/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200, """
                    {"model":"real-model","choices":[{"message":{"content":null,"tool_calls":[
                      {"id":"call_9","type":"function","function":{"name":"get_resume","arguments":"{\\"resumeId\\":1}"}}
                    ]},"finish_reason":"tool_calls"}],"usage":{"total_tokens":4}}
                    """);
        });
        server.createContext("/v1/notools/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 400, "{\"error\":{\"message\":\"tools are not supported by this model\"}}");
        });
        server.createContext("/v1/toolerr/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                write(out, "data: {\"error\":{\"message\":\"tool calling is not supported\"}}\n\n");
            }
        });
        server.createContext("/v1/badrequest/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 400, "{\"error\":{\"message\":\"invalid model\"}}");
        });
        server.createContext("/bad/chat/completions", exchange ->
                respond(exchange, 401, "{\"error\":\"invalid token\"}"));
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    @Test
    void chatParsesContentModelAndUsage() {
        ChatResult result = new OpenAiCompatibleClient(baseUrl + "/v1", "sk-test")
                .chat("requested-model", List.of(ChatMessage.user("hi")));

        assertThat(result.content()).isEqualTo("你好");
        assertThat(result.model()).isEqualTo("real-model");
        assertThat(result.totalTokens()).isEqualTo(5);
        assertThat(LAST_AUTH.get()).isEqualTo("Bearer sk-test");
    }

    @Test
    void chatJsonRequestsJsonObjectFormat() {
        new OpenAiCompatibleClient(baseUrl + "/v1", "sk-test")
                .chatJson("m", List.of(ChatMessage.user("hi")));

        assertThat(LAST_BODY.get()).contains("\"response_format\":{\"type\":\"json_object\"}");
        assertThat(LAST_BODY.get()).contains("\"temperature\":0.2");
        assertThat(LAST_BODY.get()).contains("\"max_tokens\":4096");
    }

    @Test
    void streamEmitsDeltasAndUsage() {
        List<StreamChunk> chunks = new OpenAiCompatibleClient(baseUrl + "/v1", "sk-test")
                .stream("m", List.of(ChatMessage.user("hi")))
                .collectList()
                .block(Duration.ofSeconds(10));

        assertThat(chunks).extracting(StreamChunk::content).containsExactly("你", "好", null);
        assertThat(chunks.get(2).totalTokens()).isEqualTo(7);
        assertThat(chunks.get(0).model()).isEqualTo("real-model");
        assertThat(LAST_BODY.get()).contains("\"max_tokens\":4096");
        assertThat(LAST_BODY.get()).doesNotContain("\"tools\"");
    }

    @Test
    void streamWithToolsSendsSchemaAndParsesToolCallDeltas() {
        ToolDefinition tool = new ToolDefinition("list_resumes", "查询简历列表",
                java.util.Map.of("type", "object", "properties", java.util.Map.of("page",
                        java.util.Map.of("type", "integer"))));
        List<StreamChunk> chunks = new OpenAiCompatibleClient(baseUrl + "/v1/tools", "sk-test")
                .stream("m", List.of(ChatMessage.user("看看我的简历")), List.of(tool))
                .collectList()
                .block(Duration.ofSeconds(10));

        assertThat(chunks).isNotNull();
        assertThat(LAST_BODY.get()).contains("\"tools\":[{\"type\":\"function\"")
                .contains("\"name\":\"list_resumes\"")
                .doesNotContain("\"tool_choice\"");
        List<ToolCallDelta> deltas = chunks.stream().flatMap(chunk -> chunk.toolCalls().stream()).toList();
        ToolCallAccumulator accumulator = new ToolCallAccumulator();
        deltas.forEach(accumulator::add);
        List<ToolCall> calls = accumulator.build();
        assertThat(calls).hasSize(1);
        assertThat(calls.get(0).id()).isEqualTo("call_1");
        assertThat(calls.get(0).name()).isEqualTo("list_resumes");
        assertThat(calls.get(0).arguments()).isEqualTo("{\"page\":1}");
        assertThat(chunks).extracting(StreamChunk::finishReason).contains("tool_calls");
        StreamChunk usage = chunks.get(chunks.size() - 1);
        assertThat(usage.promptTokens()).isEqualTo(10);
        assertThat(usage.completionTokens()).isEqualTo(2);
        assertThat(usage.totalTokens()).isEqualTo(12);
    }

    @Test
    void messagePayloadsSupportAssistantToolCallsAndToolResults() {
        new OpenAiCompatibleClient(baseUrl + "/v1", "sk-test").chat("m", List.of(
                ChatMessage.user("查一下"),
                ChatMessage.assistantToolCalls(List.of(new ToolCall("call_1", "list_resumes", "{}")), null),
                ChatMessage.tool("call_1", "{\"items\":[]}")));

        assertThat(LAST_BODY.get())
                .contains("\"role\":\"assistant\"")
                .contains("\"content\":null")
                .contains("\"tool_calls\":[{\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"list_resumes\",\"arguments\":\"{}\"}}]")
                .contains("\"role\":\"tool\"")
                .contains("\"tool_call_id\":\"call_1\"");
    }

    @Test
    void nonStreamingToolCallsAreParsed() {
        ChatResult result = new OpenAiCompatibleClient(baseUrl + "/v1/toolresp", "sk-test")
                .chat("m", List.of(ChatMessage.user("查简历")));

        assertThat(result.content()).isEmpty();
        assertThat(result.toolCalls()).containsExactly(new ToolCall("call_9", "get_resume", "{\"resumeId\":1}"));
        assertThat(result.finishReason()).isEqualTo("tool_calls");
    }

    @Test
    void toolsUnsupportedHttpErrorIsClassified() {
        ToolDefinition tool = new ToolDefinition("list_resumes", "查询简历", java.util.Map.of("type", "object"));
        assertThatThrownBy(() -> new OpenAiCompatibleClient(baseUrl + "/v1/notools", "sk-test")
                .stream("m", List.of(ChatMessage.user("hi")), List.of(tool))
                .collectList()
                .block(Duration.ofSeconds(10)))
                .isInstanceOf(ToolCallingUnsupportedException.class)
                .hasMessageNotContaining("not supported by this model");
    }

    @Test
    void toolsUnsupportedErrorFrameIsClassified() {
        ToolDefinition tool = new ToolDefinition("list_resumes", "查询简历", java.util.Map.of("type", "object"));
        assertThatThrownBy(() -> new OpenAiCompatibleClient(baseUrl + "/v1/toolerr", "sk-test")
                .stream("m", List.of(ChatMessage.user("hi")), List.of(tool))
                .collectList()
                .block(Duration.ofSeconds(10)))
                .isInstanceOf(ToolCallingUnsupportedException.class);
    }

    @Test
    void ordinaryHttpErrorsAreNotClassifiedAsToolUnsupported() {
        ToolDefinition tool = new ToolDefinition("list_resumes", "查询简历", java.util.Map.of("type", "object"));
        assertThatThrownBy(() -> new OpenAiCompatibleClient(baseUrl + "/v1/badrequest", "sk-test")
                .stream("m", List.of(ChatMessage.user("hi")), List.of(tool))
                .collectList()
                .block(Duration.ofSeconds(10)))
                .isInstanceOfSatisfying(LlmException.class,
                        ex -> assertThat(ex).isNotInstanceOf(ToolCallingUnsupportedException.class))
                .hasMessageContaining("HTTP 400");
        assertThatThrownBy(() -> new OpenAiCompatibleClient(baseUrl + "/bad", "sk-test")
                .stream("m", List.of(ChatMessage.user("hi")), List.of(tool))
                .collectList()
                .block(Duration.ofSeconds(10)))
                .isInstanceOfSatisfying(LlmException.class,
                        ex -> assertThat(ex).isNotInstanceOf(ToolCallingUnsupportedException.class));
    }

    @Test
    void streamWithoutDoneMarkerFails() {
        assertThatThrownBy(() -> new OpenAiCompatibleClient(baseUrl + "/v1/nodone", "sk-test")
                .stream("m", List.of(ChatMessage.user("hi")))
                .collectList()
                .block(Duration.ofSeconds(10)))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("未正常结束");
    }

    @Test
    void streamErrorFrameIsSanitized() {
        assertThatThrownBy(() -> new OpenAiCompatibleClient(baseUrl + "/v1/errorframe", "sk-test")
                .stream("m", List.of(ChatMessage.user("hi")))
                .collectList()
                .block(Duration.ofSeconds(10)))
                .isInstanceOf(LlmException.class)
                .hasMessage("上游流式响应返回错误")
                .hasMessageNotContaining("secret-internal");
    }

    @Test
    void listModelsReturnsIds() {
        assertThat(new OpenAiCompatibleClient(baseUrl + "/v1", "sk-test").listModels())
                .containsExactly("Qwen3.8-27B", "other");
    }

    @Test
    void httpErrorIsSanitized() {
        LlmClient client = new OpenAiCompatibleClient(baseUrl + "/bad", "sk-secret-value");

        assertThatThrownBy(() -> client.chat("m", List.of(ChatMessage.user("hi"))))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("HTTP 401")
                .hasMessageNotContaining("sk-secret-value");
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
