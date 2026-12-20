package com.jobpilot.modules.chat.tool;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.jobpilot.common.llm.ToolDefinition;
import org.springframework.stereotype.Component;

/** 收集全部只读 ChatTool，生成模型可用的工具定义并按名称分发。 */
@Component
public class ChatToolRegistry {

    private static final String DEFAULT_LABEL = "业务数据";

    private final Map<String, ChatTool> byName;

    public ChatToolRegistry(List<ChatTool> tools) {
        Map<String, ChatTool> map = new LinkedHashMap<>();
        for (ChatTool tool : tools) {
            if (map.putIfAbsent(tool.name(), tool) != null) {
                throw new IllegalStateException("重复的对话工具名称: " + tool.name());
            }
        }
        this.byName = Collections.unmodifiableMap(map);
    }

    public List<ToolDefinition> definitions() {
        return byName.values().stream()
                .map(tool -> new ToolDefinition(tool.name(), tool.description(), tool.parameters()))
                .toList();
    }

    public ChatTool find(String name) {
        return name == null ? null : byName.get(name);
    }

    public String labelOf(String name) {
        ChatTool tool = find(name);
        return tool == null ? DEFAULT_LABEL : tool.label();
    }

    public int size() {
        return byName.size();
    }
}
