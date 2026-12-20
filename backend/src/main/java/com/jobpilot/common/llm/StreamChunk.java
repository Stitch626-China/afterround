package com.jobpilot.common.llm;

import java.util.List;

/**
 * 流式响应中的一个分块。
 *
 * @param content          增量文本，可能为 null（仅携带 model / usage / tool_calls 的分块）
 * @param model            上游回显的模型名，可能为 null
 * @param totalTokens      总 token，仅最后一个分块可能携带，可能为 null
 * @param promptTokens     输入 token，上游未返回时为 null
 * @param completionTokens 输出 token，上游未返回时为 null
 * @param toolCalls        tool_calls 增量片段；普通文本分块为空列表
 * @param finishReason     上游结束原因，可能为 null
 */
public record StreamChunk(String content, String model, Integer totalTokens,
                          Integer promptTokens, Integer completionTokens,
                          List<ToolCallDelta> toolCalls, String finishReason) {

    public StreamChunk {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    /** 兼容既有调用方：纯文本分块。 */
    public StreamChunk(String content, String model, Integer totalTokens) {
        this(content, model, totalTokens, null, null, List.of(), null);
    }
}
