package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 向量入库开关：上传解析完成后是否自动算向量并写入 chunk.embedding。
 * 默认开启；F3 的集成测试用 app.indexing.auto=false 保持“停在 CHUNKED”的旧语义。
 */
@ConfigurationProperties(prefix = "app.indexing")
public record IndexingProperties(boolean auto) {
}
