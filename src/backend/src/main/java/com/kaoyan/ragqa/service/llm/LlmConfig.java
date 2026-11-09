package com.kaoyan.ragqa.service.llm;

/**
 * 一次大模型调用的完整配置快照。
 * 由 LlmConfigResolver 在请求线程按当前登录用户解析，异步 SSE 线程只读这个不可变对象，
 * 避免异步线程再去读 ThreadLocal / 请求上下文。
 */
public record LlmConfig(
        String provider,
        String baseUrl,
        String apiKey,
        String model,
        Double temperature,
        Integer maxTokens) {

    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }
}
