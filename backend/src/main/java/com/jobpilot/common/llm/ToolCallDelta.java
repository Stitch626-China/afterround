package com.jobpilot.common.llm;

/** 流式响应中 tool_calls 的一个增量片段；id / name 可能只在首帧出现，arguments 可能分多帧拼接。 */
public record ToolCallDelta(Integer index, String id, String name, String arguments) {
}
