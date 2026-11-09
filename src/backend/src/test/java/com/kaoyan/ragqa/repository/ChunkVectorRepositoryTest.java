package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.Chunk;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 向量读写集成测试：真实 PostgreSQL + 合成 512 维向量，不加载 90MB 模型。
 * @Transactional 让每个用例跑完自动回滚，不污染种子数据。
 */
@SpringBootTest
@Transactional
class ChunkVectorRepositoryTest {

    private static final int DIMENSION = 512;

    @Autowired
    private ChunkVectorRepository chunkVectorRepository;

    @Autowired
    private ChunkRepository chunkRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Test
    void returnsNearestChunkInCosineOrder() {
        long kbId = createKnowledgeBase("order");
        long documentId = createDocument(kbId);
        Chunk first = saveChunk(documentId, kbId, 0, "第一块");
        Chunk second = saveChunk(documentId, kbId, 1, "第二块");
        Chunk third = saveChunk(documentId, kbId, 2, "第三块");

        chunkVectorRepository.writeEmbeddings(
                List.of(first.getId(), second.getId(), third.getId()),
                List.of(axis(0), axis(1), axis(2)));

        List<ChunkVectorRepository.VectorMatch> hits =
                chunkVectorRepository.search(kbId, axis(0), 3);

        assertThat(hits).hasSize(3);
        assertThat(hits.get(0).chunkId()).isEqualTo(first.getId());
        assertThat(hits.get(0).score()).isCloseTo(1.0, within(1e-6));
        assertThat(hits).extracting(ChunkVectorRepository.VectorMatch::score)
                .isSortedAccordingTo((a, b) -> Double.compare(b, a));
    }

    @Test
    void searchIsStrictlyFilteredByKnowledgeBase() {
        long firstKb = createKnowledgeBase("isolationA");
        long secondKb = createKnowledgeBase("isolationB");
        long firstChunk = saveChunk(createDocument(firstKb), firstKb, 0, "A 库片段").getId();
        long secondChunk = saveChunk(createDocument(secondKb), secondKb, 0, "B 库片段").getId();

        chunkVectorRepository.writeEmbeddings(List.of(firstChunk), List.of(axis(0)));
        chunkVectorRepository.writeEmbeddings(List.of(secondChunk), List.of(axis(0)));

        List<ChunkVectorRepository.VectorMatch> hits =
                chunkVectorRepository.search(firstKb, axis(0), 10);

        assertThat(hits).isNotEmpty();
        assertThat(hits).extracting(ChunkVectorRepository.VectorMatch::chunkId)
                .containsOnly(firstChunk);
    }

    @Test
    void chunksWithoutEmbeddingAreNotReturned() {
        long kbId = createKnowledgeBase("missing");
        long documentId = createDocument(kbId);
        Chunk indexed = saveChunk(documentId, kbId, 0, "已入库");
        Chunk unindexed = saveChunk(documentId, kbId, 1, "未入库");

        chunkVectorRepository.writeEmbeddings(List.of(indexed.getId()), List.of(axis(0)));

        List<ChunkVectorRepository.VectorMatch> hits =
                chunkVectorRepository.search(kbId, axis(0), 10);

        assertThat(hits).extracting(ChunkVectorRepository.VectorMatch::chunkId)
                .contains(indexed.getId())
                .doesNotContain(unindexed.getId());
        assertThat(chunkVectorRepository.countEmbeddedByDocumentId(documentId)).isEqualTo(1);
    }

    @Test
    void documentsNotYetIndexedAreNotReturned() {
        long kbId = createKnowledgeBase("notIndexed");
        long chunkedDocument = createDocument(kbId, DocumentStatus.CHUNKED);
        long failedDocument = createDocument(kbId, DocumentStatus.FAILED);
        Chunk chunked = saveChunk(chunkedDocument, kbId, 0, "已分块但未完成入库");
        Chunk failed = saveChunk(failedDocument, kbId, 0, "入库失败后的残留向量");

        chunkVectorRepository.writeEmbeddings(
                List.of(chunked.getId(), failed.getId()),
                List.of(axis(0), axis(0)));

        List<ChunkVectorRepository.VectorMatch> hits =
                chunkVectorRepository.search(kbId, axis(0), 10);

        assertThat(hits).isEmpty();
        // 向量本身确实写进去了，只是检索按文档状态把它挡在外面
        assertThat(chunkVectorRepository.countEmbeddedByDocumentId(chunkedDocument)).isEqualTo(1);
        assertThat(chunkVectorRepository.countEmbeddedByDocumentId(failedDocument)).isEqualTo(1);
    }

    @Test
    void batchWriteStoresEveryVector() {
        long kbId = createKnowledgeBase("batch");
        long documentId = createDocument(kbId);
        List<Chunk> chunks = List.of(
                saveChunk(documentId, kbId, 0, "块一"),
                saveChunk(documentId, kbId, 1, "块二"),
                saveChunk(documentId, kbId, 2, "块三"));

        int[] updated = chunkVectorRepository.writeEmbeddings(
                chunks.stream().map(Chunk::getId).toList(),
                List.of(axis(0), axis(1), axis(2)));

        assertThat(updated).containsOnly(1);
        assertThat(chunkVectorRepository.countEmbeddedByDocumentId(documentId))
                .isEqualTo(chunks.size());
    }

    private long createKnowledgeBase(String suffix) {
        return knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, "F5-" + suffix + "-" + UUID.randomUUID(), "F5 向量测试临时库"))
                .getId();
    }

    private long createDocument(long knowledgeBaseId) {
        return createDocument(knowledgeBaseId, DocumentStatus.INDEXED);
    }

    private long createDocument(long knowledgeBaseId, DocumentStatus status) {
        return documentRepository.saveAndFlush(new Document(
                knowledgeBaseId, "test.md", "/tmp/test.md",
                UUID.randomUUID().toString().replace("-", ""), status))
                .getId();
    }

    private Chunk saveChunk(long documentId, long knowledgeBaseId, int index, String text) {
        return chunkRepository.saveAndFlush(new Chunk(documentId, knowledgeBaseId, index, text));
    }

    /** 第 axis 维为 1、其余为 0 的单位向量：两两正交，余弦相似度可直接判定排序。 */
    private static float[] axis(int axis) {
        float[] vector = new float[DIMENSION];
        vector[axis] = 1f;
        return vector;
    }
}
