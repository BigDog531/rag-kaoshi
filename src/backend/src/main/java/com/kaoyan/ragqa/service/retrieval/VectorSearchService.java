package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.config.RetrievalProperties;
import com.kaoyan.ragqa.repository.ChunkVectorRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        String trimmed = validateQuery(query);
        return search(knowledgeBaseId, trimmed, topK, embeddingService.embed(trimmed));
    }

    /**
     * 复用已经算好的问题向量：缓存未命中后直接拿同一份向量检索，避免同一问题 embed 两次。
     */
    public List<SearchResultResponse> search(Long knowledgeBaseId, String query, Integer topK,
                                             float[] queryVector) {
        requireKnowledgeBase(knowledgeBaseId);
        validateQuery(query);
        List<ChunkVectorRepository.VectorMatch> hits =
                topHits(knowledgeBaseId, topK, queryVector);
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

    /**
     * 只返回命中块本身，不做相邻块扩展。
     * 出题需要“一段可引用的原文”，扩展出来的邻居块会稀释引用校验并把 Prompt 撑大。
     */
    public List<SearchResultResponse> searchCore(Long knowledgeBaseId, String query, Integer topK) {
        String trimmed = validateQuery(query);
        return searchCore(knowledgeBaseId, trimmed, topK, embeddingService.embed(trimmed));
    }

    public List<SearchResultResponse> searchCore(Long knowledgeBaseId, String query, Integer topK,
                                                 float[] queryVector) {
        requireKnowledgeBase(knowledgeBaseId);
        validateQuery(query);
        return toResults(topHits(knowledgeBaseId, topK, queryVector));
    }

    /**
     * 多题连问：按题号拆分后逐题检索，再按分数合并去重。
     * 拆不出多题（或只拆出 1 段）时完全走原 search，单题行为不变。
     *
     * 多题路径不做相邻块扩展：每题配额本来就少，扩展会挤占其他题的上下文。
     * 传入的 queryVector 只代表整体语义，多题时必须对每个子问题重新 embedding。
     */
    public List<SearchResultResponse> searchMulti(Long knowledgeBaseId, String query, Integer topK,
                                                  float[] queryVector) {
        String trimmed = validateQuery(query);
        List<String> parts = MultiQuestionSplitter.split(trimmed, properties.multiQuestionMaxParts());
        if (parts.size() <= 1) {
            return queryVector == null
                    ? search(knowledgeBaseId, trimmed, topK)
                    : search(knowledgeBaseId, trimmed, topK, queryVector);
        }

        requireKnowledgeBase(knowledgeBaseId);
        // 只做范围校验：每题配额由 multiQuestionTopK 决定，整体上限是 maxContextChunks
        resolveLimit(topK);
        Map<Long, ChunkVectorRepository.VectorMatch> merged = new LinkedHashMap<>();
        for (String part : parts) {
            float[] vector = embeddingService.embed(part);
            chunkVectorRepository.search(knowledgeBaseId, vector, properties.multiQuestionTopK())
                    .stream()
                    .filter(match -> match.score() >= properties.minSimilarity())
                    .forEach(match -> merged.merge(match.chunkId(), match,
                            (existing, incoming) ->
                                    existing.score() >= incoming.score() ? existing : incoming));
        }
        List<ChunkVectorRepository.VectorMatch> ordered = merged.values().stream()
                .sorted(Comparator.comparingDouble(ChunkVectorRepository.VectorMatch::score).reversed())
                .limit(properties.maxContextChunks())
                .sorted(Comparator.comparing(ChunkVectorRepository.VectorMatch::documentId)
                        .thenComparingInt(ChunkVectorRepository.VectorMatch::chunkIndex))
                .toList();
        return toResults(ordered);
    }

    /** topK 范围 + 向量校验后取带阈值的 Top-K；知识库归属由调用方先校验，三条路径共用这一份口径。 */
    private List<ChunkVectorRepository.VectorMatch> topHits(Long knowledgeBaseId, Integer topK,
                                                            float[] queryVector) {
        int limit = resolveLimit(topK);
        if (queryVector == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "检索向量不能为空");
        }
        if (queryVector.length != embeddingService.dimension()) {
            throw new IllegalStateException("检索向量维度 " + queryVector.length
                    + " 与配置 " + embeddingService.dimension() + " 不一致");
        }
        return chunkVectorRepository.search(knowledgeBaseId, queryVector, limit).stream()
                .filter(match -> match.score() >= properties.minSimilarity())
                .toList();
    }

    private void requireKnowledgeBase(Long knowledgeBaseId) {
        if (knowledgeBaseId == null || !knowledgeBaseRepository.existsById(knowledgeBaseId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "知识库不存在: " + knowledgeBaseId);
        }
    }

    private int resolveLimit(Integer topK) {
        int limit = topK == null ? properties.topK() : topK;
        if (limit < 1 || limit > MAX_TOP_K) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "topK 必须在 1.." + MAX_TOP_K + " 之间");
        }
        return limit;
    }

    private static String validateQuery(String query) {
        if (query == null || query.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "检索问题不能为空");
        }
        return query.trim();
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
