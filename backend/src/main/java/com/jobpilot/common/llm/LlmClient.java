package com.jobpilot.common.llm;

import java.util.List;

import reactor.core.publisher.Flux;

/**
 * 模型客户端抽象：隔离 OpenAI 兼容协议细节，便于替换实现或测试打桩。
 */
public interface LlmClient {

    /** 非流式对话。 */
    ChatResult chat(String model, List<ChatMessage> messages);

    /** 非流式对话，要求上游返回 JSON 对象（{@code response_format=json_object}）。 */
    ChatResult chatJson(String model, List<ChatMessage> messages);

    /** 流式对话，分块完成时 Flux 结束。 */
    Flux<StreamChunk> stream(String model, List<ChatMessage> messages);

    /**
     * 带工具定义的流式对话。
     *
     * <p>默认实现：未提供工具时退化为普通流式；提供工具但实现不支持时抛
     * {@link ToolCallingUnsupportedException}，供对话层自动降级。
     */
    default Flux<StreamChunk> stream(String model, List<ChatMessage> messages, List<ToolDefinition> tools) {
        if (tools == null || tools.isEmpty()) {
            return stream(model, messages);
        }
        return Flux.error(new ToolCallingUnsupportedException(501, "当前模型客户端不支持工具调用"));
    }

    /** 拉取上游可用模型名列表。 */
    List<String> listModels();
}
