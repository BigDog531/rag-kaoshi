package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 问答参数：问题长度与多轮历史窗口全部走配置，不在代码里写魔法数字。
 * history-max-messages = 0 表示不注入历史（仍会落库，只是不带给模型）。
 */
@ConfigurationProperties(prefix = "app.chat")
public record ChatProperties(
        int maxQuestionChars,
        int historyMaxMessages,
        int historyMaxChars) {

    public ChatProperties {
        if (maxQuestionChars < 1 || maxQuestionChars > 10000) {
            throw new IllegalArgumentException("app.chat.max-question-chars 必须在 1..10000 之间");
        }
        if (historyMaxMessages < 0 || historyMaxMessages > 20) {
            throw new IllegalArgumentException("app.chat.history-max-messages 必须在 0..20 之间");
        }
        if (historyMaxChars < 0 || historyMaxChars > 10000) {
            throw new IllegalArgumentException("app.chat.history-max-chars 必须在 0..10000 之间");
        }
    }
}
