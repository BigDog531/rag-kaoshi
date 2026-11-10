package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.config.RetrievalProperties;
import com.kaoyan.ragqa.repository.ChunkVectorRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * 向量检索：问题 → 向量 → 按知识库过滤的余弦 Top-K → 相似度阈值过滤。
 * 不做 Prompt、不调大模型、不做缓存（F7/F10）。
 */
@Service
public class VectorSearchService {

    private static final int MAX_TOP_K = 50;

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final EmbeddingService embeddingService;
    private final ChunkVectorRepository chunkVectorRepository;
    private final RetrievalProperties properties;

    public VectorSearchService(KnowledgeBaseRepository knowledgeBaseRepository,
                               EmbeddingService embeddingService,
                               ChunkVectorRepository chunkVectorRepository,
                               RetrievalProperties properties) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.embeddingService = embeddingService;
        this.chunkVectorRepository = chunkVectorRepository;
        this.properties = properties;
    }

    public List<SearchResultResponse> search(Long knowledgeBaseId, String query, Integer topK) {
        if (knowledgeBaseId == null || !knowledgeBaseRepository.existsById(knowledgeBaseId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "知识库不存在: " + knowledgeBaseId);
        }
        if (query == null || query.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "检索问题不能为空");
        }
        int limit = topK == null ? properties.topK() : topK;
        if (limit < 1 || limit > MAX_TOP_K) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "topK 必须在 1.." + MAX_TOP_K + " 之间");
        }

        float[] queryVector = embeddingService.embed(query.trim());
        if (queryVector.length != embeddingService.dimension()) {
            throw new IllegalStateException("检索向量维度 " + queryVector.length
                    + " 与配置 " + embeddingService.dimension() + " 不一致");
        }

        List<ChunkVectorRepository.VectorMatch> hits =
                chunkVectorRepository.search(knowledgeBaseId, queryVector, limit).stream()
                        .filter(match -> match.score() >= properties.minSimilarity())
                        .toList();
        if (hits.isEmpty() || !properties.expansionEnabled()) {
            return toResults(hits);
        }

        // 命中块的前后邻居一起进上下文：分块会把连续推导切断，只喂命中块看不到前因后果
        List<ChunkVectorRepository.NeighborRange> ranges = ChunkExpansion.ranges(
                hits, properties.expandTopN(), properties.neighborRadius());
        List<ChunkVectorRepository.VectorMatch> neighbors =
                chunkVectorRepository.findAdjacent(knowledgeBaseId, queryVector, ranges);
        return toResults(ChunkExpansion.merge(hits, neighbors, properties.maxContextChunks()));
    }

    private static List<SearchResultResponse> toResults(
            List<ChunkVectorRepository.VectorMatch> matches) {
        return matches.stream()
                .map(match -> new SearchResultResponse(
                        match.chunkId(), match.documentId(), match.fileName(),
                        match.text(), round(match.score())))
                .toList();
    }

    private static double round(double score) {
        return Math.round(score * 10000.0) / 10000.0;
    }
}
