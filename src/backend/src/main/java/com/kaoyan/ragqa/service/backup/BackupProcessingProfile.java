package com.kaoyan.ragqa.service.backup;

import com.kaoyan.ragqa.config.EmbeddingProperties;
import com.kaoyan.ragqa.config.ParseProperties;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * 当前实例的分块 / Embedding 参数快照。
 * 导出时写进 manifest，导入时与包内记录比对，避免"参数不同却静默重建出不同分块"。
 */
@Component
public class BackupProcessingProfile {

    private final ParseProperties parseProperties;
    private final EmbeddingProperties embeddingProperties;

    public BackupProcessingProfile(ParseProperties parseProperties,
                                   EmbeddingProperties embeddingProperties) {
        this.parseProperties = parseProperties;
        this.embeddingProperties = embeddingProperties;
    }

    public BackupManifest.ProcessingInfo current() {
        ParseProperties.Chunking chunk = parseProperties.chunk();
        return new BackupManifest.ProcessingInfo(
                new BackupManifest.Chunking(
                        chunk.maxChars(), chunk.overlapChars(), chunk.minChars()),
                new BackupManifest.EmbeddingInfo(
                        embeddingProperties.provider(),
                        embeddingProperties.dimension(),
                        modelName()));
    }

    /**
     * 模型标识只取目录名（如 bge-small-zh-v1.5），不用完整路径：
     * 导出与导入可能发生在不同机器 / 容器里，绝对路径必然不同。
     * API 兜底模式直接用配置的模型名。
     */
    private String modelName() {
        if ("api".equals(embeddingProperties.provider())) {
            return embeddingProperties.api().model();
        }
        Path modelPath = Path.of(embeddingProperties.local().modelPath()).normalize();
        Path parent = modelPath.getParent();
        return parent != null && parent.getFileName() != null
                ? parent.getFileName().toString()
                : modelPath.getFileName().toString();
    }
}
