package com.jobpilot.common.llm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 按 index 合并流式 tool_calls 增量。
 *
 * <p>id / name 取首个非空值，arguments 按出现顺序拼接；缺失 index 的片段并入最后一个调用，
 * 缺失 id 时生成稳定的 call_&lt;index&gt;，保证 assistant tool_calls 与 tool 消息成对。
 */
public class ToolCallAccumulator {

    private final Map<Integer, Builder> byIndex = new LinkedHashMap<>();
    private Integer lastIndex;

    public void add(ToolCallDelta delta) {
        if (delta == null) {
            return;
        }
        int index;
        if (delta.index() != null) {
            index = delta.index();
        } else if (lastIndex != null) {
            index = lastIndex;
        } else {
            index = 0;
        }
        lastIndex = index;
        Builder builder = byIndex.computeIfAbsent(index, key -> new Builder());
        if (builder.id == null && delta.id() != null && !delta.id().isBlank()) {
            builder.id = delta.id();
        }
        if (builder.name == null && delta.name() != null && !delta.name().isBlank()) {
            builder.name = delta.name();
        }
        if (delta.arguments() != null) {
            builder.arguments.append(delta.arguments());
        }
    }

    public boolean isEmpty() {
        return byIndex.isEmpty();
    }

    /** 按首次出现顺序输出完整工具调用。 */
    public List<ToolCall> build() {
        List<ToolCall> calls = new ArrayList<>(byIndex.size());
        for (Map.Entry<Integer, Builder> entry : byIndex.entrySet()) {
            Builder builder = entry.getValue();
            if (builder.name == null || builder.name.isBlank()) {
                continue;
            }
            String id = builder.id == null || builder.id.isBlank()
                    ? "call_" + entry.getKey() : builder.id;
            calls.add(new ToolCall(id, builder.name, builder.arguments.toString()));
        }
        return calls;
    }

    private static final class Builder {
        private String id;
        private String name;
        private final StringBuilder arguments = new StringBuilder();
    }
}
