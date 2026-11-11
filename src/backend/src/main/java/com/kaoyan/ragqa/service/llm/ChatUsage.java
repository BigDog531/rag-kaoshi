package com.kaoyan.ragqa.service.llm;

/**
 * 一次大模型调用的 token 消耗。
 * estimated=true 表示厂商没有返回 usage，数值是按字符估算的，页面必须标注「估算」。
 */
public record ChatUsage(int inputTokens, int outputTokens, boolean estimated) {

    public ChatUsage {
        inputTokens = Math.max(0, inputTokens);
        outputTokens = Math.max(0, outputTokens);
    }

    public int totalTokens() {
        return inputTokens + outputTokens;
    }

    public static ChatUsage empty() {
        return new ChatUsage(0, 0, false);
    }
}
