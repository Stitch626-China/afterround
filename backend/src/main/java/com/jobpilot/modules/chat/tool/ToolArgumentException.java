package com.jobpilot.modules.chat.tool;

/** 工具参数不合法（模型传入的 JSON 参数类型 / 范围不符合约定）。 */
public class ToolArgumentException extends RuntimeException {

    public ToolArgumentException(String message) {
        super(message);
    }
}
