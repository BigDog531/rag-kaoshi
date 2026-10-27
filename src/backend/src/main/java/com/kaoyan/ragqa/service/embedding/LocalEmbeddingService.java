package com.kaoyan.ragqa.service.embedding;

import com.kaoyan.ragqa.config.EmbeddingProperties;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 本地 bge-small-zh-v1.5 实现：模型懒加载，首次调用才创建 ONNX session。
 * 默认 provider=local，因此现有 F1–F3 测试不会被 90MB 模型拖慢。
 */
@Service
@ConditionalOnProperty(prefix = "app.embedding", name = "provider",
        havingValue = "local", matchIfMissing = true)
public class LocalEmbeddingService implements EmbeddingService {

    private final EmbeddingProperties properties;
    private volatile BgeOnnxEncoder encoder;

    public LocalEmbeddingService(EmbeddingProperties properties) {
        this.properties = properties;
    }

    @Override
    public float[] embed(String text) {
        if (text == null || text.isBlank()) {
            throw new EmbeddingException("Embedding 输入文本不能为空");
        }
        return embedBatch(List.of(text)).get(0);
    }

    @Override
    public List<float[]> embedBatch(List<String> texts) {
        if (texts == null) {
            throw new EmbeddingException("Embedding 输入列表不能为空");
        }
        if (texts.isEmpty()) {
            return List.of();
        }
        for (int i = 0; i < texts.size(); i++) {
            String text = texts.get(i);
            if (text == null || text.isBlank()) {
                throw new EmbeddingException("Embedding 输入文本不能为空（第 " + (i + 1) + " 条）");
            }
        }

        BgeOnnxEncoder current = encoder();
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += properties.batchSize()) {
            int to = Math.min(from + properties.batchSize(), texts.size());
            Collections.addAll(vectors, current.encode(texts.subList(from, to)));
        }
        return vectors;
    }

    @Override
    public int dimension() {
        return properties.dimension();
    }

    private BgeOnnxEncoder encoder() {
        BgeOnnxEncoder current = encoder;
        if (current == null) {
            synchronized (this) {
                current = encoder;
                if (current == null) {
                    current = new BgeOnnxEncoder(properties);
                    encoder = current;
                }
            }
        }
        return current;
    }

    @PreDestroy
    public void close() {
        BgeOnnxEncoder current = encoder;
        if (current != null) {
            current.close();
            encoder = null;
        }
    }
}
