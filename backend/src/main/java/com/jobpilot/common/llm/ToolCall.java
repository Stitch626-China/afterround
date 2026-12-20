package com.jobpilot.common.llm;

/** 模型发起的一次工具调用；arguments 保留上游返回的 JSON 字符串，由工具层解析与校验。 */
public record ToolCall(String id, String name, String arguments) {
}
