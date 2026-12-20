package com.jobpilot.modules.chat.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.jobpilot.modules.prompt.catalog.PromptVersionSource;
import com.jobpilot.modules.prompt.service.PromptRegistry;
import com.jobpilot.modules.prompt.service.PromptTemplate;
import org.junit.jupiter.api.Test;

class ChatPromptFactoryTest {

    private static PromptTemplate template(String system) {
        return new PromptTemplate("chat-assistant", system, "", "chat-assistant-v1", "hash",
                PromptVersionSource.BUILTIN);
    }

    @Test
    void replacesToolAvailabilityForBothModes() {
        PromptRegistry registry = mock(PromptRegistry.class);
        when(registry.template("chat-assistant")).thenReturn(template("规则。{{toolAvailability}} 结束"));

        ChatPromptFactory factory = new ChatPromptFactory(registry);
        assertThat(factory.system(true))
                .contains("已提供只读查询工具")
                .doesNotContain("{{toolAvailability}}");
        assertThat(factory.system(false))
                .contains("未提供任何工具")
                .contains("不得声称已读取");
    }

    @Test
    void appendsAvailabilityNoteWhenPlaceholderMissing() {
        PromptRegistry registry = mock(PromptRegistry.class);
        when(registry.template("chat-assistant")).thenReturn(template("旧版模板没有占位符"));

        ChatPromptFactory factory = new ChatPromptFactory(registry);
        assertThat(factory.system(false))
                .contains("旧版模板没有占位符")
                .contains("未提供任何工具");
    }

    @Test
    void readsRegistryOnEveryCallSoPublishedPromptTakesEffect() {
        PromptRegistry registry = mock(PromptRegistry.class);
        when(registry.template("chat-assistant"))
                .thenReturn(template("第一版 {{toolAvailability}}"))
                .thenReturn(template("第二版 {{toolAvailability}}"));

        ChatPromptFactory factory = new ChatPromptFactory(registry);
        assertThat(factory.system(true)).contains("第一版");
        assertThat(factory.system(true)).contains("第二版");
    }
}
