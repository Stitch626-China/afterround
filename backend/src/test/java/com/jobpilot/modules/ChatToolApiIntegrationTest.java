package com.jobpilot.modules;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.JsonNode;
import com.jobpilot.AbstractIntegrationTest;
import com.jobpilot.infrastructure.llm.ProviderClientRegistry;
import com.jobpilot.modules.chat.dto.ChatStreamEvent;
import com.jobpilot.modules.prompt.catalog.PromptCatalog;
import com.jobpilot.modules.prompt.service.PromptRegistry;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * 模型对话工具调用端到端集成测试：真实 PostgreSQL + 本地假 OpenAI 上游。
 *
 * <p>覆盖「tool_calls → 只读工具 → 最终回答」链路与「不支持工具自动降级」链路，
 * 验证只落 USER/ASSISTANT 两条消息，且多轮模型调用逐次写 llm_call_logs。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIf("com.jobpilot.AbstractIntegrationTest#dockerAvailable")
class ChatToolApiIntegrationTest extends AbstractIntegrationTest {

    private static final String MODEL = "tool-model";

    private static HttpServer upstream;
    private static String upstreamBase;
    private static final AtomicInteger TOOL_CALLS = new AtomicInteger();
    private static final AtomicInteger FALLBACK_CALLS = new AtomicInteger();
    private static final List<String> TOOL_BODIES = Collections.synchronizedList(new ArrayList<>());
    private static final List<String> FALLBACK_BODIES = Collections.synchronizedList(new ArrayList<>());

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ProviderClientRegistry clientRegistry;

    @Autowired
    private PromptRegistry promptRegistry;

    @Autowired
    private PromptCatalog promptCatalog;

    private WebTestClient client;

    @BeforeAll
    static void startUpstream() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/tool/chat/completions", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            TOOL_BODIES.add(body);
            int call = TOOL_CALLS.incrementAndGet();
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                if (call == 1) {
                    write(out, "data: {\"model\":\"tool-real\",\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"list_resumes\",\"arguments\":\"{\\\"page\\\":1,\\\"size\\\":5}\"}}]}}]}\n\n");
                    write(out, "data: {\"model\":\"tool-real\",\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n");
                    write(out, "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2,\"total_tokens\":12}}\n\n");
                    write(out, "data: [DONE]\n\n");
                } else {
                    write(out, "data: {\"model\":\"tool-real\",\"choices\":[{\"delta\":{\"content\":\"已查看你的简历列表。\"}}]}\n\n");
                    write(out, "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":5,\"total_tokens\":17}}\n\n");
                    write(out, "data: [DONE]\n\n");
                }
            }
        });
        upstream.createContext("/fallback/chat/completions", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            FALLBACK_BODIES.add(body);
            int call = FALLBACK_CALLS.incrementAndGet();
            if (call == 1) {
                respond(exchange, 400, "{\"error\":{\"message\":\"tools are not supported by this model\"}}");
                return;
            }
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                write(out, "data: {\"model\":\"plain-real\",\"choices\":[{\"delta\":{\"content\":\"普通回答。\"}}]}\n\n");
                write(out, "data: {\"choices\":[],\"usage\":{\"total_tokens\":6}}\n\n");
                write(out, "data: [DONE]\n\n");
            }
        });
        upstream.start();
        upstreamBase = "http://127.0.0.1:" + upstream.getAddress().getPort();
    }

    @AfterAll
    static void stopUpstream() {
        upstream.stop(0);
    }

    @BeforeEach
    void setUp() {
        client = WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port)
                .responseTimeout(Duration.ofSeconds(60)).build();
        TOOL_CALLS.set(0);
        FALLBACK_CALLS.set(0);
        TOOL_BODIES.clear();
        FALLBACK_BODIES.clear();
        jdbc.update("DELETE FROM chat_messages");
        jdbc.update("DELETE FROM chat_sessions");
        jdbc.update("DELETE FROM llm_call_logs");
        jdbc.update("DELETE FROM llm_models");
        jdbc.update("DELETE FROM llm_providers");
        jdbc.update("DELETE FROM llm_global_setting");
        jdbc.update("DELETE FROM llm_prompt_versions");
        promptCatalog.all().forEach(spec -> promptRegistry.invalidate(spec.key()));
        clientRegistry.invalidate("toolp");
        clientRegistry.invalidate("fallbackp");
    }

    @Test
    @DisplayName("工具调用：模型发起 list_resumes → 执行只读工具 → 输出最终回答并逐轮记日志")
    void toolCallingFlowPersistsOnlyFinalAnswer() {
        createProvider("toolp", upstreamBase + "/tool", MODEL);
        setGlobal("toolp", MODEL);
        long sessionId = createSession();

        List<ChatStreamEvent> events = send(sessionId, "看看我的简历");

        assertThat(events).extracting(ChatStreamEvent::type)
                .containsExactly("tool_start", "tool_end", "delta", "done");
        assertThat(events.get(0).toolLabel()).isEqualTo("简历");
        assertThat(events.stream().filter(e -> "delta".equals(e.type())).map(ChatStreamEvent::content).toList())
                .containsExactly("已查看你的简历列表。");
        ChatStreamEvent done = events.get(events.size() - 1);
        assertThat(done.totalTokens()).isEqualTo(29);
        assertThat(done.model()).isEqualTo("tool-real");

        assertThat(TOOL_BODIES).hasSize(2);
        assertThat(TOOL_BODIES.get(0)).contains("\"tools\":[{\"type\":\"function\"").contains("list_resumes");
        assertThat(TOOL_BODIES.get(1)).contains("\"role\":\"tool\"").contains("\"tool_call_id\":\"call_1\"")
                .contains("\\\"items\\\"");
        assertThat(FALLBACK_BODIES).isEmpty();

        client.get().uri("/api/chat/sessions/{id}/messages", sessionId).exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.data.length()").isEqualTo(2)
                .jsonPath("$.data[0].role").isEqualTo("USER")
                .jsonPath("$.data[1].role").isEqualTo("ASSISTANT")
                .jsonPath("$.data[1].content").isEqualTo("已查看你的简历列表。")
                .jsonPath("$.data[1].llmModel").isEqualTo("tool-real");
        Integer logs = jdbc.queryForObject(
                "SELECT count(*) FROM llm_call_logs WHERE scene = 'CHAT' AND success = true", Integer.class);
        assertThat(logs).isEqualTo(2);
        Integer sessionsProcessing = jdbc.queryForObject(
                "SELECT count(*) FROM chat_sessions WHERE status = 'PROCESSING'", Integer.class);
        assertThat(sessionsProcessing).isZero();
    }

    @Test
    @DisplayName("自动降级：上游返回 400 不支持 tools 时改用普通对话并保留 fallback 事件")
    void unsupportedToolsFallBackToPlainChat() {
        createProvider("fallbackp", upstreamBase + "/fallback", MODEL);
        setGlobal("fallbackp", MODEL);
        long sessionId = createSession();

        List<ChatStreamEvent> events = send(sessionId, "你好");

        assertThat(events).extracting(ChatStreamEvent::type)
                .containsExactly("fallback", "delta", "done");
        assertThat(events.get(0).message()).contains("不支持");
        assertThat(events.stream().filter(e -> "delta".equals(e.type())).map(ChatStreamEvent::content).toList())
                .containsExactly("普通回答。");

        assertThat(FALLBACK_BODIES).hasSize(2);
        assertThat(FALLBACK_BODIES.get(0)).contains("\"tools\":");
        assertThat(FALLBACK_BODIES.get(1)).doesNotContain("\"tools\":");
        assertThat(FALLBACK_BODIES.get(1)).contains("本次未提供任何工具");

        client.get().uri("/api/chat/sessions/{id}/messages", sessionId).exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.data.length()").isEqualTo(2)
                .jsonPath("$.data[1].content").isEqualTo("普通回答。");
        Integer failed = jdbc.queryForObject(
                "SELECT count(*) FROM llm_call_logs WHERE scene = 'CHAT' AND success = false", Integer.class);
        Integer succeeded = jdbc.queryForObject(
                "SELECT count(*) FROM llm_call_logs WHERE scene = 'CHAT' AND success = true", Integer.class);
        assertThat(failed).isEqualTo(1);
        assertThat(succeeded).isEqualTo(1);
    }

    private List<ChatStreamEvent> send(long sessionId, String content) {
        List<ServerSentEvent<ChatStreamEvent>> events = client.post()
                .uri("/api/chat/sessions/{id}/messages", sessionId)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue(Map.of("content", content))
                .exchange().expectStatus().isOk()
                .returnResult(new ParameterizedTypeReference<ServerSentEvent<ChatStreamEvent>>() { })
                .getResponseBody()
                .collectList()
                .block(Duration.ofSeconds(30));
        assertThat(events).isNotNull();
        return events.stream().map(ServerSentEvent::data).toList();
    }

    private void createProvider(String key, String baseUrl, String model) {
        client.post().uri("/api/llm/providers").contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("providerKey", key, "label", key, "baseUrl", baseUrl, "apiKey", "sk-12345678test"))
                .exchange().expectStatus().isOk();
        client.post().uri("/api/llm/providers/{key}/models", key)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("modelName", model, "label", model, "isDefault", true))
                .exchange().expectStatus().isOk();
    }

    private void setGlobal(String providerKey, String model) {
        client.put().uri("/api/llm/global").contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("defaultProviderKey", providerKey, "defaultModel", model))
                .exchange().expectStatus().isOk();
    }

    private long createSession() {
        JsonNode body = client.post().uri("/api/chat/sessions")
                .contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of())
                .exchange().expectStatus().isOk()
                .expectBody(JsonNode.class).returnResult().getResponseBody();
        assertThat(body).isNotNull();
        return body.path("data").path("id").asLong();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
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
