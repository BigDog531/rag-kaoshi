package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.config.RetrievalProperties;
import com.kaoyan.ragqa.repository.ChunkVectorRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 向量检索：问题 → 向量 → 按知识库过滤的余弦 Top-K → 相似度阈值过滤。
 * 不做 Prompt、不调大模型、不做缓存（F7/F10）。
 * 资料开头的「说明块」（`>` 适用 / 已覆盖 / 待补充 / 用途…）在 ChunkVectorRepository
 * 三条取块路径里统一剔除（D115），检索结果里不会出现说明块。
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
     *
     * 这是问答与 /search 的公共入口，走「向量 + 术语词面兜底」的混合取候选（D109）。
     */
    public List<SearchResultResponse> search(Long knowledgeBaseId, String query, Integer topK,
                                             float[] queryVector) {
        requireKnowledgeBase(knowledgeBaseId);
        String trimmed = validateQuery(query);
        List<ChunkVectorRepository.VectorMatch> hits =
                hybridHits(knowledgeBaseId, trimmed, topK, queryVector);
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
     * 候选 = 向量 Top-K ∪ 术语词面命中，术语命中优先占名额，其余名额仍由向量命中补齐。
     *
     * 为什么需要（D109）：块文本开头带章节标题路径，同一文档的块共享这段前缀，
     * 向量分数被压成一坨（实测整篇都在 0.55~0.66），问法口语化时真正讲该术语的块
     * 反而挤不进 Top-K，模型拿到一堆同主题无关块，只能回答「资料未覆盖」。
     * 术语（IPv4/CIDR/TTL…）在原文里一定原样出现，用 ILIKE 先把这批块捞出来，
     * 再按真实余弦距离排序；分数一律保留原始相似度，不伪造、不加权。
     *
     * 关闭开关（app.retrieval.lexical-fallback-enabled=false）即完全回到纯向量检索。
     */
    private List<ChunkVectorRepository.VectorMatch> hybridHits(Long knowledgeBaseId, String query,
                                                               Integer topK, float[] queryVector) {
        List<ChunkVectorRepository.VectorMatch> vectorHits = topHits(knowledgeBaseId, topK, queryVector);
        if (!properties.lexicalFallbackActive()) {
            return vectorHits;
        }
        List<String> terms = LexicalTerms.extract(query, properties.lexicalMaxTerms());
        if (terms.isEmpty()) {
            return vectorHits;
        }
        // 先多取几倍候选再在内存里按「标题是否讲这个术语」重排：SQL 只按距离取前 N，
        // 直接 LIMIT 会先把「正文顺带提一句」的块捞进来，标题块反而被截掉。
        int fetchLimit = Math.min(MAX_TOP_K, properties.lexicalTopK() * 3);
        List<ChunkVectorRepository.VectorMatch> lexicalHits =
                chunkVectorRepository
                        .searchByTerms(knowledgeBaseId, queryVector, terms, fetchLimit)
                        .stream()
                        .filter(match -> match.score() >= properties.minSimilarity())
                        .sorted(Comparator
                                .comparingInt((ChunkVectorRepository.VectorMatch match) ->
                                        pathTermHits(match, terms)).reversed()
                                .thenComparing(Comparator.comparingDouble(
                                        ChunkVectorRepository.VectorMatch::score).reversed()))
                        .limit(properties.lexicalTopK())
                        .toList();
        if (lexicalHits.isEmpty()) {
            return vectorHits;
        }
        int limit = resolveLimit(topK);
        Map<Long, ChunkVectorRepository.VectorMatch> merged = new LinkedHashMap<>();
        lexicalHits.forEach(hit -> merged.putIfAbsent(hit.chunkId(), hit));
        vectorHits.forEach(hit -> merged.putIfAbsent(hit.chunkId(), hit));
        return List.copyOf(merged.values().stream().limit(limit).toList());
    }

    /**
     * 术语命中「章节标题」的个数。块文本第一行是标题路径、换行后才是正文，
     * 标题里出现术语说明这一节就在讲它（如「5. IPv4 分组 > 5.1 结构」），
     * 只在正文顺带提一句的块（如「3. 组播地址」里提到 IPv4 组播）权重更低。
     * 词面候选先按这个排、再按余弦距离排，避免"提到过"压过"正在讲"。
     */
    private static int pathTermHits(ChunkVectorRepository.VectorMatch match, List<String> terms) {
        String text = match.text();
        if (text == null) {
            return 0;
        }
        int newline = text.indexOf('\n');
        if (newline <= 0) {
            return 0;
        }
        String path = text.substring(0, newline).toLowerCase(Locale.ROOT);
        int hits = 0;
        for (String term : terms) {
            if (path.contains(term.toLowerCase(Locale.ROOT))) {
                hits++;
            }
        }
        return hits;
    }

    /**
     * 只返回命中块本身，不做相邻块扩展。
     * 出题需要“一段可引用的原文”，扩展出来的邻居块会稀释引用校验并把 Prompt 撑大。
     *
     * 刻意不走词面兜底（D109）：出题选材已经有「考点名 → 章节路径 → 关键词」的分步检索，
     * 这里保持纯向量口径，避免两套候选逻辑叠加后引用对不上。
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
     * 批量把一组检索词向量化，供出题选材等多主题检索与 {@link #searchCore(Long, String, Integer, float[])} 配合使用：
     * 一次批量推理替代逐条 embed，返回顺序与入参一致。空列表返回空列表；空白检索词按单条口径抛 400。
     */
    public List<float[]> embedQueries(List<String> queries) {
        if (queries == null || queries.isEmpty()) {
            return List.of();
        }
        List<String> trimmed = new ArrayList<>(queries.size());
        for (String query : queries) {
            trimmed.add(validateQuery(query));
        }
        return embeddingService.embedBatch(trimmed);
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
        // 一次性批量向量化，替代逐题单条推理：顺序与 parts 一致，单条 embed 内部本就走同一条批量编码路径
        List<float[]> partVectors = embeddingService.embedBatch(parts);
        if (partVectors == null || partVectors.size() != parts.size()) {
            throw new IllegalStateException("Embedding 返回条数与多题拆分数不一致");
        }
        Map<Long, ChunkVectorRepository.VectorMatch> merged = new LinkedHashMap<>();
        for (int i = 0; i < parts.size(); i++) {
            float[] vector = partVectors.get(i);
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
