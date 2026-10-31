package com.kaoyan.ragqa.service.llm;

/**
 * 一轮历史对话：role 只允许 user / assistant，与 OpenAI messages 的角色命名保持一致。
 * 本轮/当前问题仍放在 ChatRequest.userPrompt，不塞进 history。
 */
public record ChatTurn(String role, String content) {

    public ChatTurn {
        if ("user".equals(role) || "assistant".equals(role)) {
            if (content == null || content.isBlank()) {
                throw new IllegalArgumentException("历史消息内容不能为空");
            }
        }
        else {
            throw new IllegalArgumentException("历史消息 role 只能是 user 或 assistant: " + role);
        }
    }

    public static ChatTurn user(String content) {
        return new ChatTurn("user", content);
    }

    public static ChatTurn assistant(String content) {
        return new ChatTurn("assistant", content);
    }
}
