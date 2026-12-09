package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 问答参数：问题长度与多轮历史窗口全部走配置，不在代码里写魔法数字。
 * history-max-messages = 0 表示不注入历史（仍会落库，只是不带给模型）。
 *
 * <p>流式线程池参数也放在这里：F15 压测 30 并发 SSE 时，原 4 并发 + 20 队列
 * 有 93.8% 的请求在建流前被 503 拒绝，因此把默认容量调到 30+ 并允许环境变量覆盖。</p>
 */
@ConfigurationProperties(prefix = "app.chat")
public record ChatProperties(
        int maxQuestionChars,
        int historyMaxMessages,
        int historyMaxChars,
        @DefaultValue("8") int streamCoreSize,
        @DefaultValue("32") int streamMaxSize,
        @DefaultValue("8") int streamQueueCapacity) {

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
        if (streamCoreSize < 1 || streamMaxSize < streamCoreSize || streamMaxSize > 200) {
            throw new IllegalArgumentException("app.chat 流式线程池必须满足 1 <= core <= max <= 200");
        }
        if (streamQueueCapacity < 0 || streamQueueCapacity > 1000) {
            throw new IllegalArgumentException("app.chat.stream-queue-capacity 必须在 0..1000 之间");
        }
    }
}
