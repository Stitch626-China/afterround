package com.jobpilot.common.llm;

/** 当前模型 / 上游不支持工具调用；由对话层识别后自动降级为普通对话。 */
public class ToolCallingUnsupportedException extends LlmException {

    public ToolCallingUnsupportedException(int status, String message) {
        super(status, message);
    }
}
