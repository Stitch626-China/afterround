package com.jobpilot.common.llm;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.channel.ChannelOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

/**
 * 手写的 OpenAI 兼容客户端（FRX.2）。
 *
 * <p>只依赖标准协议：{@code POST /chat/completions}、{@code GET /models}；
 * 不写任何厂商 if-else。Model 只在请求体中传，因此同一 Provider 下新增模型无需重建客户端。
 */
public class OpenAiCompatibleClient implements LlmClient {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(120);
    private static final int ERROR_BODY_LIMIT = 300;
    private static final int DEFAULT_MAX_TOKENS = 4096;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleClient.class);

    private final WebClient web;
    private final int maxTokens;
    private final Duration timeout;

    public OpenAiCompatibleClient(String baseUrl, String apiKey) {
        this(baseUrl, apiKey, DEFAULT_MAX_TOKENS, DEFAULT_TIMEOUT);
    }

    public OpenAiCompatibleClient(String baseUrl, String apiKey, int maxTokens) {
        this(baseUrl, apiKey, maxTokens, DEFAULT_TIMEOUT);
    }

    /** 允许按上游延迟调整超时（评测 / 慢网关）；生产默认 120s。 */
    public OpenAiCompatibleClient(String baseUrl, String apiKey, int maxTokens, Duration timeout) {
        HttpClient http = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 5_000)
                .responseTimeout(timeout);
        this.web = WebClient.builder()
                .baseUrl(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .clientConnector(new ReactorClientHttpConnector(http))
                .build();
        this.maxTokens = maxTokens;
        this.timeout = timeout;
    }

    @Override
    public ChatResult chat(String model, List<ChatMessage> messages) {
        return chat(model, messages, false);
    }

    @Override
    public ChatResult chatJson(String model, List<ChatMessage> messages) {
        return chat(model, messages, true);
    }

    @Override
    public Flux<StreamChunk> stream(String model, List<ChatMessage> messages) {
        return stream(model, messages, List.of());
    }

    @Override
    public Flux<StreamChunk> stream(String model, List<ChatMessage> messages, List<ToolDefinition> tools) {
        List<ToolDefinition> definitions = tools == null ? List.of() : tools;
        boolean toolsActive = !definitions.isEmpty();
        Map<String, Object> body = payload(model, messages, true, definitions);
        body.put("stream_options", Map.of("include_usage", true));
        AtomicBoolean finished = new AtomicBoolean(false);
        return web.post()
                .uri("/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue(body)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response -> toError(response, toolsActive))
                .bodyToFlux(new ParameterizedTypeReference<ServerSentEvent<String>>() { })
                .doOnNext(event -> {
                    if ("[DONE]".equals(event.data())) {
                        finished.set(true);
                    }
                })
                .takeUntil(event -> "[DONE]".equals(event.data()))
                .map(ServerSentEvent::data)
                .filter(data -> data != null && !data.isBlank() && !"[DONE]".equals(data))
                .map(data -> toChunk(data, toolsActive))
                .filter(Objects::nonNull)
                // 上游未发送 [DONE] 就正常断开时不能把残缺回答当成功
                .concatWith(Mono.defer(() -> finished.get()
                        ? Mono.empty()
                        : Mono.error(new LlmException(502, "上游流式响应未正常结束"))));
    }

    @Override
    public List<String> listModels() {
        JsonNode node = web.get()
                .uri("/models")
                .retrieve()
                .onStatus(HttpStatusCode::isError, response -> toError(response, false))
                .bodyToMono(JsonNode.class)
                .block(timeout);
        List<String> models = new ArrayList<>();
        if (node != null) {
            node.path("data").forEach(item -> {
                if (item.hasNonNull("id")) {
                    models.add(item.get("id").asText());
                }
            });
        }
        return models;
    }

    private ChatResult chat(String model, List<ChatMessage> messages, boolean jsonMode) {
        Map<String, Object> body = payload(model, messages, false, List.of());
        if (jsonMode) {
            body.put("response_format", Map.of("type", "json_object"));
            // 结构化分析固定低温度，保证同一份输入两次分析的重点与结论稳定
            body.put("temperature", 0.2);
        }
        JsonNode node = web.post()
                .uri("/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response -> toError(response, false))
                .bodyToMono(JsonNode.class)
                .block(timeout);
        if (node == null || !node.path("choices").isArray() || node.path("choices").isEmpty()) {
            throw new LlmException(502, "上游响应缺少 choices");
        }
        JsonNode choice = node.path("choices").path(0);
        JsonNode message = choice.path("message");
        JsonNode usage = node.path("usage");
        return new ChatResult(
                message.hasNonNull("content") ? message.get("content").asText() : "",
                node.path("model").asText(model),
                intOrNull(usage.path("prompt_tokens")),
                intOrNull(usage.path("completion_tokens")),
                intOrNull(usage.path("total_tokens")),
                toolCallsFrom(message.path("tool_calls")),
                textOrNull(choice.get("finish_reason")));
    }

    private StreamChunk toChunk(String data, boolean toolsActive) {
        JsonNode node;
        try {
            node = MAPPER.readTree(data);
        } catch (Exception ex) {
            // 坏帧不能静默丢弃，也不能把上游原文透传给调用方
            log.warn("上游流式响应不是合法 JSON: {}", truncate(data));
            throw new LlmException(502, "上游流式响应格式错误");
        }
        if (node.has("error")) {
            String raw = node.get("error").toString();
            log.warn("上游流式响应返回错误: {}", truncate(raw));
            if (toolsActive && looksLikeToolUnsupported(raw)) {
                throw new ToolCallingUnsupportedException(400, "当前模型不支持工具调用");
            }
            throw new LlmException(502, "上游流式响应返回错误");
        }
        JsonNode choices = node.path("choices");
        JsonNode choice = choices.isArray() && !choices.isEmpty() ? choices.path(0) : null;
        JsonNode delta = choice == null ? null : choice.path("delta");
        String content = delta == null ? null : textOrNull(delta.get("content"));
        List<ToolCallDelta> toolCalls = delta == null ? List.of() : toolCallDeltasFrom(delta.path("tool_calls"));
        String finishReason = choice == null ? null : textOrNull(choice.get("finish_reason"));
        String model = textOrNull(node.get("model"));
        JsonNode usage = node.path("usage");
        Integer prompt = intOrNull(usage.path("prompt_tokens"));
        Integer completion = intOrNull(usage.path("completion_tokens"));
        Integer total = intOrNull(usage.path("total_tokens"));
        if (content == null && model == null && prompt == null && completion == null && total == null
                && toolCalls.isEmpty() && finishReason == null) {
            return null;
        }
        return new StreamChunk(content, model, total, prompt, completion, toolCalls, finishReason);
    }

    private Mono<? extends Throwable> toError(ClientResponse response, boolean toolsActive) {
        return response.bodyToMono(String.class)
                .defaultIfEmpty("")
                .map(body -> {
                    int status = response.statusCode().value();
                    // 上游错误原文只进日志，不回显给前端、不落库，避免内部信息透传
                    log.warn("上游 HTTP {} 错误响应: {}", status, truncate(body));
                    if (toolsActive && isToolUnsupportedStatus(status) && looksLikeToolUnsupported(body)) {
                        return new ToolCallingUnsupportedException(status, "当前模型不支持工具调用");
                    }
                    return new LlmException(status, "上游服务返回 HTTP " + status);
                });
    }

    private static boolean isToolUnsupportedStatus(int status) {
        return status == 400 || status == 404 || status == 405 || status == 422 || status == 501;
    }

    /** 只在错误正文明确提到工具/函数调用且带不支持语义时归类，避免把普通 400 误判为可降级。 */
    private static boolean looksLikeToolUnsupported(String body) {
        if (body == null || body.isBlank()) {
            return false;
        }
        String text = body.toLowerCase(Locale.ROOT);
        boolean mentionsTools = text.contains("tool") || text.contains("function calling")
                || text.contains("function_call");
        boolean unsupported = text.contains("not supported") || text.contains("unsupported")
                || text.contains("does not support") || text.contains("doesn't support")
                || text.contains("unknown") || text.contains("unrecognized")
                || text.contains("not allowed") || text.contains("not permitted");
        return mentionsTools && unsupported;
    }

    private Map<String, Object> payload(String model, List<ChatMessage> messages, boolean stream,
                                        List<ToolDefinition> tools) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", messagePayloads(messages));
        body.put("stream", stream);
        // NFR7：单次任务 token 硬上限，超限由上游中断并返回明确错误
        body.put("max_tokens", maxTokens);
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools.stream().map(tool -> {
                Map<String, Object> function = new LinkedHashMap<>();
                function.put("name", tool.name());
                function.put("description", tool.description() == null ? "" : tool.description());
                function.put("parameters", tool.parameters() == null ? Map.of() : tool.parameters());
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("type", "function");
                item.put("function", function);
                return item;
            }).toList());
        }
        return body;
    }

    /** 文本消息保持 {role, content}；带图片时 content 转为 OpenAI 视觉数组格式；工具消息使用 tool 协议字段。 */
    private static List<Map<String, Object>> messagePayloads(List<ChatMessage> messages) {
        return messages.stream().map(message -> {
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("role", message.role());
            String text = message.content() == null ? "" : message.content();
            if ("tool".equals(message.role())) {
                node.put("tool_call_id", message.toolCallId());
                node.put("content", text);
                return node;
            }
            if (message.toolCalls() != null && !message.toolCalls().isEmpty()) {
                // 无前置说明文本时按协议传 null（而非空串），兼容更严格的 OpenAI 实现
                node.put("content", message.content());
                node.put("tool_calls", message.toolCalls().stream().map(call -> {
                    Map<String, Object> function = new LinkedHashMap<>();
                    function.put("name", call.name());
                    function.put("arguments", call.arguments() == null ? "" : call.arguments());
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", call.id());
                    item.put("type", "function");
                    item.put("function", function);
                    return item;
                }).toList());
                return node;
            }
            if (message.imageUrl() == null) {
                node.put("content", text);
            } else {
                node.put("content", List.of(
                        Map.of("type", "text", "text", text),
                        Map.of("type", "image_url", "image_url", Map.of("url", message.imageUrl()))));
            }
            return node;
        }).toList();
    }

    private static List<ToolCall> toolCallsFrom(JsonNode array) {
        if (array == null || !array.isArray() || array.isEmpty()) {
            return List.of();
        }
        List<ToolCall> calls = new ArrayList<>();
        for (JsonNode item : array) {
            if (item == null) {
                continue;
            }
            String id = textOrNull(item.get("id"));
            JsonNode function = item.path("function");
            String name = textOrNull(function.get("name"));
            if (name == null || name.isBlank()) {
                continue;
            }
            String arguments = function.hasNonNull("arguments") ? function.get("arguments").asText() : "";
            calls.add(new ToolCall(id == null || id.isBlank() ? "call_" + calls.size() : id, name, arguments));
        }
        return calls;
    }

    private static List<ToolCallDelta> toolCallDeltasFrom(JsonNode array) {
        if (array == null || !array.isArray() || array.isEmpty()) {
            return List.of();
        }
        List<ToolCallDelta> deltas = new ArrayList<>();
        for (JsonNode item : array) {
            if (item == null) {
                continue;
            }
            Integer index = intOrNull(item.get("index"));
            String id = textOrNull(item.get("id"));
            JsonNode function = item.path("function");
            String name = textOrNull(function.get("name"));
            String arguments = function.hasNonNull("arguments") ? function.get("arguments").asText() : null;
            deltas.add(new ToolCallDelta(index, id, name, arguments));
        }
        return deltas;
    }

    private static Integer intOrNull(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull() ? null : node.asInt();
    }

    private static String textOrNull(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull() ? null : node.asText();
    }

    private static String truncate(String text) {
        String value = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        return value.length() <= ERROR_BODY_LIMIT ? value : value.substring(0, ERROR_BODY_LIMIT);
    }
}
