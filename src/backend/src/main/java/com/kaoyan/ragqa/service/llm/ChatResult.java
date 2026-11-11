package com.kaoyan.ragqa.service.llm;

/**
 * 一次大模型调用的结果。
 * usage 为厂商返回的 token 消耗；厂商没返回时为 null，由 LlmGateway 估算后补上。
 */
public record ChatResult(String content, String model, boolean streamed, ChatUsage usage) {

    /** 保留 F6 的三参构造：既有调用与测试零改动。 */
    public ChatResult(String content, String model, boolean streamed) {
        this(content, model, streamed, null);
    }
}
