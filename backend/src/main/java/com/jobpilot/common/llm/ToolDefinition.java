package com.jobpilot.common.llm;

import java.util.Map;

/** OpenAI 兼容 function calling 的工具定义（parameters 为 JSON Schema）。 */
public record ToolDefinition(String name, String description, Map<String, Object> parameters) {
}
