package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.KnowledgeBaseIndexVersionService;
import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.service.retrieval.VectorSearchService;
import com.kaoyan.ragqa.web.dto.RagChatRequest;
import com.kaoyan.ragqa.web.dto.RagChatResponse;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 缓存命中/失效的集成测试：真实 qa_cache 表 + 真实会话落库，只把检索和模型换成 mock。
 * 关键断言是「模型被调用了几次」——缓存命中必须做到 0 次模型调用。
 */
@SpringBootTest
@Transactional
class RagChatCacheIntegrationTest {

    private static final String QUESTION = "CSMA/CD 是怎么做冲突检测的";
    private static final LlmConfig RAW_CONFIG = new LlmConfig(
            "deepseek", "https://api.deepseek.com", "test-key", "deepseek-chat", null, null);
    private static final ResolvedLlmConfig CONFIG =
            new ResolvedLlmConfig(1L, "测试档案", RAW_CONFIG, null, null);

    @Autowired
    private RagChatService ragChatService;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private KnowledgeBaseIndexVersionService indexVersionService;

    @MockitoBean
    private VectorSearchService vectorSearchService;

    @MockitoBean
    private LlmGateway llmGateway;

    @MockitoBean
    private LlmConfigResolver llmConfigResolver;

    @MockitoBean
    private EmbeddingService embeddingService;

    private long knowledgeBaseId;
    private float[] questionVector;

    @BeforeEach
    void setUp() {
        when(llmConfigResolver.resolve(eq(1L), any())).thenReturn(CONFIG);
        knowledgeBaseId = knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, "F11-cache-" + UUID.randomUUID(), "缓存测试临时库")).getId();
        questionVector = new float[512];
        questionVector[0] = 1f;
        when(embeddingService.embed(anyString())).thenReturn(questionVector);
        when(vectorSearchService.searchMulti(eq(knowledgeBaseId), anyString(), any(), any(float[].class)))
                .thenReturn(List.of(new SearchResultResponse(1001L, 247L, "408.md",
                        "CSMA/CD 是载波监听多点接入/碰撞检测协议", 0.75)));
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult("CSMA/CD 先听后发[1]", "deepseek-chat", false));
    }

    @Test
    void identicalQuestionHitsExactCacheWithoutCallingModel() {
        RagChatResponse first = ask(QUESTION);
        RagChatResponse second = ask(QUESTION);

        assertThat(first.cached()).isFalse();
        assertThat(second.cached()).isTrue();
        assertThat(second.answer()).isEqualTo(first.answer());
        assertThat(second.grounded()).isTrue();
        assertThat(second.citations()).hasSize(1);
        verify(llmGateway, times(1)).chat(any(), any(), any());
        verify(llmGateway, times(1)).recordCached(any(), any());
    }

    @Test
    void similarQuestionHitsSemanticCache() {
        ask(QUESTION);

        RagChatResponse second = ask("CSMA/CD 如何进行冲突检测？");

        assertThat(second.cached()).isTrue();
        verify(llmGateway, times(1)).chat(any(), any(), any());
    }

    @Test
    void indexVersionBumpInvalidatesCache() {
        ask(QUESTION);

        indexVersionService.bump(knowledgeBaseId);
        RagChatResponse afterBump = ask(QUESTION);

        assertThat(afterBump.cached()).isFalse();
        verify(llmGateway, times(2)).chat(any(), any(), any());
    }

    @Test
    void followUpQuestionIsNeverCached() {
        RagChatResponse first = ask(QUESTION);

        RagChatResponse second = ragChatService.chat(ragChatService.prepare(
                knowledgeBaseId, new RagChatRequest(QUESTION, first.sessionId()), 1L));

        assertThat(second.cached()).isFalse();
        verify(llmGateway, times(2)).chat(any(), any(), any());
        verify(llmGateway, never()).recordCached(any(), any());
    }

    private RagChatResponse ask(String question) {
        return ragChatService.chat(ragChatService.prepare(
                knowledgeBaseId, new RagChatRequest(question, null), 1L));
    }
}
