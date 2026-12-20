package com.jobpilot.common.llm;

import java.util.List;

/**
 * 一次非流式对话的结果。
 *
 * @param content          模型回答文本
 * @param model            上游响应中回显的真实模型名（可用于识别网关别名）
 * @param promptTokens     输入 token，上游未返回时为 null
 * @param completionTokens 输出 token，上游未返回时为 null
 * @param totalTokens      总 token，上游未返回时为 null
 * @param toolCalls        模型发起的工具调用；无调用为空列表
 * @param finishReason     上游结束原因，可能为 null
 */
public record ChatResult(
        String content,
        String model,
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens,
        List<ToolCall> toolCalls,
        String finishReason) {

    public ChatResult {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    /** 兼容既有调用方：无工具调用的普通结果。 */
    public ChatResult(String content, String model, Integer promptTokens, Integer completionTokens,
                      Integer totalTokens) {
        this(content, model, promptTokens, completionTokens, totalTokens, List.of(), null);
    }
}
