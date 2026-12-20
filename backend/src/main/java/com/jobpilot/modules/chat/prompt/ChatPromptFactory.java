package com.jobpilot.modules.chat.prompt;

import com.jobpilot.modules.prompt.service.PromptRegistry;
import org.springframework.stereotype.Component;

/**
 * 模型对话的系统提示词工厂：读取工作台 chat-assistant 生效版本并替换工具可用性占位符。
 *
 * <p>每次调用都实时读取 registry（不缓存模板），保证工作台发布后下一次对话立即生效。
 */
@Component
public class ChatPromptFactory {

    public static final String PROMPT_KEY = "chat-assistant";
    static final String TOOL_AVAILABILITY = "{{toolAvailability}}";

    private static final String TOOLS_ENABLED_NOTE =
            "本次已提供只读查询工具：需要业务事实时请先调用工具获取，再基于工具结果回答；不要编造未查询到的记录。";
    private static final String TOOLS_DISABLED_NOTE =
            "本次未提供任何工具：请不要调用工具或假装调用工具，只依据当前会话与已有信息回答，"
                    + "不得声称已读取或查询了简历、岗位、复盘等业务数据。";

    private final PromptRegistry registry;

    public ChatPromptFactory(PromptRegistry registry) {
        this.registry = registry;
    }

    public String system(boolean toolsEnabled) {
        String template = registry.template(PROMPT_KEY).system();
        String note = toolsEnabled ? TOOLS_ENABLED_NOTE : TOOLS_DISABLED_NOTE;
        if (template != null && template.contains(TOOL_AVAILABILITY)) {
            return template.replace(TOOL_AVAILABILITY, note);
        }
        // 历史 DB 模板缺少占位符时追加兜底说明，避免无工具却声称能查询业务数据
        return (template == null ? "" : template) + "\n\n" + note;
    }
}
