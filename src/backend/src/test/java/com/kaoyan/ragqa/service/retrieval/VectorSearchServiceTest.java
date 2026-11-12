package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.config.RetrievalProperties;
import com.kaoyan.ragqa.entity.Chunk;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.ChunkRepository;
import com.kaoyan.ragqa.repository.ChunkVectorRepository;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 检索服务集成测试：真实 bge 模型 + 真实 PostgreSQL。
 * 预置三块不同主题的真实向量，验证“载波监听多路访问”能命中 CSMA/CD 片段。
 */
@Tag("real-model")
@SpringBootTest
@Transactional
class VectorSearchServiceTest {

    @Autowired
    private VectorSearchService vectorSearchService;

    @Autowired
    private EmbeddingService embeddingService;

    @Autowired
    private ChunkVectorRepository chunkVectorRepository;

    @Autowired
    private ChunkRepository chunkRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    private long knowledgeBaseId;

    @BeforeEach
    void setUp() {
        knowledgeBaseId = knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, "F5-search-" + UUID.randomUUID(), "F5 检索测试临时库")).getId();
        long documentId = documentRepository.saveAndFlush(new Document(
                knowledgeBaseId, "search.md", "/tmp/search.md",
                UUID.randomUUID().toString().replace("-", ""), DocumentStatus.INDEXED)).getId();

        List<String> texts = List.of(
                "CSMA/CD 是载波监听多点接入/碰撞检测协议，用于共享式以太网的介质访问控制。",
                "利率市场化是金融改革的重要方向，涉及存贷款利率与货币政策传导。",
                "二叉树的中序遍历顺序是左子树、根节点、右子树，可用于表达式求值。");
        List<Chunk> chunks = chunkRepository.saveAllAndFlush(texts.stream()
                .map(text -> new Chunk(documentId, knowledgeBaseId,
                        texts.indexOf(text), text))
                .toList());

        chunkVectorRepository.writeEmbeddings(
                chunks.stream().map(Chunk::getId).toList(),
                embeddingService.embedBatch(texts));
    }

    @Test
    void findsRelevantChunkBySemanticMeaning() {
        List<SearchResultResponse> results =
                vectorSearchService.search(knowledgeBaseId, "载波监听多路访问是怎么冲突检测的", 3);

        assertThat(results).isNotEmpty();
        assertThat(results.get(0).text()).contains("CSMA/CD");
        assertThat(results.get(0).fileName()).isEqualTo("search.md");
        assertThat(results.get(0).documentId()).isNotNull();
        assertThat(results.get(0).score()).isBetween(0.0, 1.0);
    }

    @Test
    void rejectsBlankQuery() {
        assertThatThrownBy(() -> vectorSearchService.search(knowledgeBaseId, "   ", 3))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("检索问题不能为空");
    }

    @Test
    void rejectsTopKOutOfRange() {
        assertThatThrownBy(() -> vectorSearchService.search(knowledgeBaseId, "CSMA/CD", 0))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("topK");
        assertThatThrownBy(() -> vectorSearchService.search(knowledgeBaseId, "CSMA/CD", 51))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("topK");
    }

    @Test
    void appliesSimilarityThreshold() {
        VectorSearchService strict = new VectorSearchService(
                knowledgeBaseRepository, embeddingService, chunkVectorRepository,
                new RetrievalProperties(3, 0.999, false, 0, 0, 3, 3, 6));

        assertThat(strict.search(knowledgeBaseId, "载波监听多路访问是怎么冲突检测的", 3))
                .isEmpty();
    }

    /** 默认配置开着相邻扩展：命中第 0 块后，第 1 块即使低于阈值也会作为上下文一起返回。 */
    @Test
    void expandsToNeighborChunksEvenBelowThreshold() {
        List<SearchResultResponse> results =
                vectorSearchService.search(knowledgeBaseId, "载波监听多路访问是怎么冲突检测的", 3);

        assertThat(results).hasSizeGreaterThanOrEqualTo(2);
        assertThat(results).extracting(SearchResultResponse::text)
                .anyMatch(text -> text.contains("CSMA/CD"))
                .anyMatch(text -> text.contains("利率市场化"));
        // 按块序号排序：CSMA/CD 是第 0 块，必然排在前面
        assertThat(results.get(0).text()).contains("CSMA/CD");
    }

    /** 关掉扩展后回到旧语义：只返回命中且过阈值的块。 */
    @Test
    void returnsOnlyHitsWhenExpansionDisabled() {
        VectorSearchService noExpansion = new VectorSearchService(
                knowledgeBaseRepository, embeddingService, chunkVectorRepository,
                new RetrievalProperties(3, 0.4, false, 1, 3, 14, 3, 6));

        assertThat(noExpansion.search(knowledgeBaseId, "载波监听多路访问是怎么冲突检测的", 3))
                .hasSize(1);
    }

    @Test
    void rejectsUnknownKnowledgeBase() {
        assertThatThrownBy(() -> vectorSearchService.search(999_999L, "CSMA/CD", 3))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("知识库不存在");
    }

    /** 多题连问：按题号拆分后每题独立检索，两个主题都应被召回。 */
    @Test
    void multiQuestionSearchCoversEachSubQuestion() {
        String multiQuestion = """
                1. 载波监听多路访问是怎么做冲突检测的？
                2. 二叉树的中序遍历是什么顺序？
                """;

        List<SearchResultResponse> results =
                vectorSearchService.searchMulti(knowledgeBaseId, multiQuestion, null, null);

        assertThat(results).extracting(SearchResultResponse::text)
                .anyMatch(text -> text.contains("CSMA/CD"))
                .anyMatch(text -> text.contains("二叉树"));
        assertThat(results).hasSizeLessThanOrEqualTo(14);
    }

    /** 单题输入走原 search：拆分不生效，结果与修复前完全一致。 */
    @Test
    void multiQuestionSearchFallsBackToSingleSearch() {
        String singleQuestion = "载波监听多路访问是怎么冲突检测的";

        List<SearchResultResponse> viaMulti =
                vectorSearchService.searchMulti(knowledgeBaseId, singleQuestion, 3, null);
        List<SearchResultResponse> viaSingle =
                vectorSearchService.search(knowledgeBaseId, singleQuestion, 3);

        assertThat(viaMulti).extracting(SearchResultResponse::text)
                .containsExactlyElementsOf(viaSingle.stream()
                        .map(SearchResultResponse::text).toList());
    }
}
