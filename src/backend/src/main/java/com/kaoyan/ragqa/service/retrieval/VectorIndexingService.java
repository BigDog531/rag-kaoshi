package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.config.EmbeddingProperties;
import com.kaoyan.ragqa.entity.Chunk;
import com.kaoyan.ragqa.repository.ChunkRepository;
import com.kaoyan.ragqa.repository.ChunkVectorRepository;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 向量入库：读文档全部 chunk → 分批 embed → 批量写 chunk.embedding。
 *
 * 不包大事务：模型推理耗时不占用数据库连接；每批 UPDATE 自动提交。
 * 中途失败会留下部分向量，但调用方会把文档置 FAILED，重解析会删块重建，
 * 不会让“半新半旧”的数据被当成成功。
 */
@Service
public class VectorIndexingService {

    private static final Logger log = LoggerFactory.getLogger(VectorIndexingService.class);

    private final DocumentRepository documentRepository;
    private final ChunkRepository chunkRepository;
    private final ChunkVectorRepository chunkVectorRepository;
    private final EmbeddingService embeddingService;
    private final EmbeddingProperties embeddingProperties;

    public VectorIndexingService(DocumentRepository documentRepository,
                                 ChunkRepository chunkRepository,
                                 ChunkVectorRepository chunkVectorRepository,
                                 EmbeddingService embeddingService,
                                 EmbeddingProperties embeddingProperties) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.chunkVectorRepository = chunkVectorRepository;
        this.embeddingService = embeddingService;
        this.embeddingProperties = embeddingProperties;
    }

    /** 返回实际入库的块数；文档不存在或没有块时抛 {@link VectorIndexException}。 */
    public int indexDocument(Long documentId) {
        if (!documentRepository.existsById(documentId)) {
            throw new VectorIndexException("文档不存在: " + documentId);
        }
        List<Chunk> chunks = chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId);
        if (chunks.isEmpty()) {
            throw new VectorIndexException("没有可入库的文本块: documentId=" + documentId);
        }

        int batchSize = embeddingProperties.batchSize();
        int dimension = embeddingService.dimension();
        int indexed = 0;
        for (int from = 0; from < chunks.size(); from += batchSize) {
            int to = Math.min(from + batchSize, chunks.size());
            List<Chunk> batch = chunks.subList(from, to);
            List<String> texts = batch.stream().map(Chunk::getRawText).toList();
            List<float[]> vectors = embeddingService.embedBatch(texts);
            validate(vectors, batch.size(), dimension);

            List<Long> chunkIds = batch.stream().map(Chunk::getId).toList();
            chunkVectorRepository.writeEmbeddings(chunkIds, vectors);
            indexed += batch.size();
        }
        log.info("向量入库: documentId={}, 块数={}", documentId, indexed);
        return indexed;
    }

    private static void validate(List<float[]> vectors, int expectedCount, int dimension) {
        if (vectors.size() != expectedCount) {
            throw new VectorIndexException(
                    "Embedding 返回条数 " + vectors.size() + " 与块数 " + expectedCount + " 不一致");
        }
        for (int i = 0; i < vectors.size(); i++) {
            float[] vector = vectors.get(i);
            if (vector == null || vector.length != dimension) {
                int actual = vector == null ? 0 : vector.length;
                throw new VectorIndexException(
                        "Embedding 第 " + (i + 1) + " 条向量维度 " + actual + "，期望 " + dimension);
            }
        }
    }
}
