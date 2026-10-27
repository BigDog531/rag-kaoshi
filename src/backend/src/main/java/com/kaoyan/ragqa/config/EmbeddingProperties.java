package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Embedding 参数：全部来自 application.yml / .env，不在代码里写魔法数字。
 * dimension 与 F1 的 chunk.embedding vector(512) 硬绑定，改维度必须先迁移数据库并重灌数据。
 */
@ConfigurationProperties(prefix = "app.embedding")
public record EmbeddingProperties(
        String provider,
        int dimension,
        int batchSize,
        int maxAttempts,
        long backoffMs,
        Local local,
        Api api) {

    public EmbeddingProperties {
        if (provider == null || provider.isBlank()) {
            provider = "local";
        }
        if (!"local".equals(provider) && !"api".equals(provider)) {
            throw new IllegalArgumentException(
                    "app.embedding.provider 只支持 local 或 api，当前为: " + provider);
        }
        if (dimension != 512) {
            throw new IllegalArgumentException(
                    "app.embedding.dimension 必须为 512（与 chunk.embedding vector(512) 一致）；"
                            + "改维度必须先迁移数据库并重灌数据");
        }
        if (batchSize < 1) {
            throw new IllegalArgumentException("app.embedding.batch-size 必须 >= 1");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("app.embedding.max-attempts 必须 >= 1");
        }
        if (backoffMs < 0) {
            throw new IllegalArgumentException("app.embedding.backoff-ms 必须 >= 0");
        }
        if (local == null) {
            throw new IllegalArgumentException("缺少 app.embedding.local 配置");
        }
        if (api == null) {
            throw new IllegalArgumentException("缺少 app.embedding.api 配置");
        }
    }

    /** 本地 ONNX 模型与 tokenizer 路径。 */
    public record Local(String modelPath, String tokenizerPath, int intraOpThreads) {
    }

    /** OpenAI 兼容 Embedding 接口配置；默认留空，仅在 provider=api 时启用。 */
    public record Api(String baseUrl, String apiKey, String model, long timeoutMs) {
    }
}
