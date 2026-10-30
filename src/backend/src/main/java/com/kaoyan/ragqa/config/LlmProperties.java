package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 大模型参数：全部来自 application.yml / .env，不在代码里写死地址与模型名。
 * base-url / api-key 有意不在启动期校验——本机可能暂时没有 Key，
 * 启动期校验会让所有 Spring 测试与本地启动被卡住；改为首次调用时给可读提示。
 */
@ConfigurationProperties(prefix = "app.llm")
public record LlmProperties(
        String provider,
        String baseUrl,
        String apiKey,
        String model,
        double temperature,
        int maxTokens,
        long timeoutMs,
        int maxAttempts,
        long backoffMs) {

    public LlmProperties {
        if (provider == null || provider.isBlank()) {
            throw new IllegalArgumentException("app.llm.provider 不能为空");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("app.llm.model 不能为空");
        }
        if (temperature < 0.0 || temperature > 2.0) {
            throw new IllegalArgumentException(
                    "app.llm.temperature 必须在 0..2 之间，当前为: " + temperature);
        }
        if (maxTokens < 1) {
            throw new IllegalArgumentException("app.llm.max-tokens 必须 >= 1");
        }
        if (timeoutMs < 1) {
            throw new IllegalArgumentException("app.llm.timeout-ms 必须 >= 1");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("app.llm.max-attempts 必须 >= 1");
        }
        if (backoffMs < 0) {
            throw new IllegalArgumentException("app.llm.backoff-ms 必须 >= 0");
        }
    }
}
