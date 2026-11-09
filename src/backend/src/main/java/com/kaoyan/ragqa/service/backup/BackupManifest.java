package com.kaoyan.ragqa.service.backup;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.List;

/**
 * 整库备份清单：zip 内 manifest.json 的内容。
 * 只记录原始文件与校验信息，不包含分块与向量——导入时按当前参数重新生成。
 * processing 记录导出时的分块与 Embedding 配置，导入时据此拒绝参数不一致的包；
 * 旧版本包没有该字段，反序列化为 null，仍允许导入。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BackupManifest(String format, int version, Instant exportedAt,
                             KnowledgeBaseInfo knowledgeBase,
                             ProcessingInfo processing,
                             List<DocumentEntry> documents) {

    public static final String FORMAT = "kaoyan-rag-kb";
    public static final int VERSION = 1;
    public static final String MANIFEST_ENTRY = "manifest.json";
    public static final String FILES_PREFIX = "files/";

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KnowledgeBaseInfo(String name, String description) {
    }

    /** 导出时的处理链参数：分块决定切片结果，Embedding 模型决定向量空间。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProcessingInfo(Chunking chunking, EmbeddingInfo embedding) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Chunking(int maxChars, int overlapChars, int minChars) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EmbeddingInfo(String provider, int dimension, String model) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DocumentEntry(String entry, String fileName, long size, String sha256, String status) {
    }
}
