package com.jobpilot.common.llm;

import java.util.List;

/**
 * OpenAI 兼容协议中的一条对话消息。
 *
 * @param role       system / user / assistant / tool
 * @param content    消息内容
 * @param imageUrl   图片输入（data URL 或公网地址）；文本消息为 null
 * @param toolCalls  assistant 发起的工具调用；普通消息为空列表
 * @param toolCallId role=tool 时对应的 tool_call_id
 */
public record ChatMessage(String role, String content, String imageUrl,
                          List<ToolCall> toolCalls, String toolCallId) {

    public ChatMessage {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    /** 兼容既有调用方：普通文本消息，不带工具字段。 */
    public ChatMessage(String role, String content, String imageUrl) {
        this(role, content, imageUrl, List.of(), null);
    }

    public static ChatMessage system(String content) {
        return new ChatMessage("system", content, null);
    }

    public static ChatMessage user(String content) {
        return new ChatMessage("user", content, null);
    }

    public static ChatMessage assistant(String content) {
        return new ChatMessage("assistant", content, null);
    }

    /** assistant 发起工具调用的一轮消息（content 可为 null 或前置说明文本）。 */
    public static ChatMessage assistantToolCalls(List<ToolCall> toolCalls, String content) {
        return new ChatMessage("assistant", content, null, toolCalls, null);
    }

    /** 工具执行结果消息，toolCallId 对应 assistant tool_calls 中的 id。 */
    public static ChatMessage tool(String toolCallId, String content) {
        return new ChatMessage("tool", content, null, List.of(), toolCallId);
    }

    /** 视觉消息（FR6.1 图片提取）：content 为提示文本，imageUrl 为 data URL。 */
    public static ChatMessage userWithImage(String content, String imageUrl) {
        return new ChatMessage("user", content, imageUrl);
    }
}
