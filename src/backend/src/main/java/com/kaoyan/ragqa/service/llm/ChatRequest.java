package com.kaoyan.ragqa.service.llm;

import java.util.List;

/**
 * 一次问答请求。temperature 为空时使用 app.llm.temperature 的默认值；
 * systemPrompt 为空时不拼 system 消息（F7 传入“只依据资料回答”的指令）。
 * history 为可选的多轮上下文（user/assistant），按时间升序；为空时与 F6 行为完全一致。
 */
public record ChatRequest(
        String systemPrompt,
        String userPrompt,
        Double temperature,
        List<ChatTurn> history) {

    public ChatRequest {
        history = history == null ? List.of() : List.copyOf(history);
    }

    /** 保留 F6 的三参构造：既有调用与测试零改动。 */
    public ChatRequest(String systemPrompt, String userPrompt, Double temperature) {
        this(systemPrompt, userPrompt, temperature, List.of());
    }

    public static ChatRequest of(String userPrompt) {
        return new ChatRequest(null, userPrompt, null, List.of());
    }
}
