package com.kaoyan.ragqa.service.llm;

/**
 * 一次问答请求。temperature 为空时使用 app.llm.temperature 的默认值；
 * systemPrompt 为空时不拼 system 消息（F7 再传入“只依据资料回答”的指令）。
 */
public record ChatRequest(String systemPrompt, String userPrompt, Double temperature) {

    public static ChatRequest of(String userPrompt) {
        return new ChatRequest(null, userPrompt, null);
    }
}
