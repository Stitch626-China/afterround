package com.jobpilot.modules.chat.tool;

import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 模型对话可调用的只读业务查询工具。
 *
 * <p>实现类只允许调用业务 Service 的读取方法；返回结果由 {@link ChatToolSupport} 序列化为 JSON。
 */
public interface ChatTool {

    String name();

    /** 下发给前端状态提示的中文展示名。 */
    String label();

    String description();

    /** JSON Schema 的 parameters 对象。 */
    Map<String, Object> parameters();

    /** 执行前校验参数；非法时抛 {@link ToolArgumentException}（不触发 tool_start 状态）。 */
    default void validate(JsonNode args) {
    }

    /**
     * 归一化参数（补默认值、去首尾空白等），仅用于重复调用判定；调用前已通过 {@link #validate}。
     */
    default JsonNode normalize(JsonNode args) {
        return args;
    }

    /** 执行只读查询，返回可序列化为 JSON 的对象。 */
    Object execute(JsonNode args);
}
