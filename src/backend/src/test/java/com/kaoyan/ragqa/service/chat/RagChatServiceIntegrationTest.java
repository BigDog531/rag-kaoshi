package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.MessageRole;
import com.kaoyan.ragqa.repository.ChatMessageJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.llm.ChatException;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.ChatTurn;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.retrieval.VectorSearchService;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.web.dto.RagChatRequest;
import com.kaoyan.ragqa.web.dto.RagChatResponse;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * RAG 问答编排集成测试：真实 PostgreSQL 写路径 + Mockito 替换检索/模型。
 * 只把外部依赖（向量检索、大模型）替换掉，其余（会话、消息、引用后处理）都走真实代码。
 */
@SpringBootTest(properties = "app.cache.enabled=false")
@Transactional
class RagChatServiceIntegrationTest {

    private static final String QUESTION = "CSMA/CD 是怎么做冲突检测的";

    @Autowired
    private RagChatService ragChatService;

    @Autowired
    private ChatSessionRepository chatSessionRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ChatMessageJdbcRepository chatMessageJdbcRepository;

    @MockitoBean
    private VectorSearchService vectorSearchService;

    @MockitoBean
    private LlmGateway llmGateway;

    @MockitoBean
    private LlmConfigResolver llmConfigResolver;

    private static final LlmConfig LLM_CONFIG = new LlmConfig(
            "deepseek", "https://api.deepseek.com", "test-key", "deepseek-chat", null, null);

    private static final ResolvedLlmConfig RESOLVED_CONFIG =
            new ResolvedLlmConfig(1L, "测试档案", LLM_CONFIG, null, null);

    private long knowledgeBaseId;
    private long otherKnowledgeBaseId;

    @BeforeEach
    void setUp() {
        when(llmConfigResolver.resolve(eq(1L), any())).thenReturn(RESOLVED_CONFIG);
        knowledgeBaseId = createKnowledgeBase("F7-chat");
        otherKnowledgeBaseId = createKnowledgeBase("F7-other");
    }

    @Test
    void createsSessionAndPersistsUserAndAssistantMessages() {
        stubHits(knowledgeBaseId, QUESTION);
        when(llmGateway.chat(any(), any(), any())).thenReturn(new ChatResult("CSMA/CD 先听后发[1]", "deepseek-chat", false));

        RagChatResponse response = ragChatService.chat(
                ragChatService.prepare(knowledgeBaseId, new RagChatRequest(QUESTION, null), 1L));

        assertThat(response.sessionId()).isPositive();
        assertThat(response.assistantMessageId()).isPositive();
        assertThat(response.grounded()).isTrue();
        assertThat(response.citations()).hasSize(2);
        assertThat(response.citations().get(0).index()).isEqualTo(1);
        assertThat(response.answer()).contains("[1]");
        assertThat(response.model()).isEqualTo("deepseek-chat");
        assertThat(response.streamed()).isFalse();

        ChatSession session = chatSessionRepository.findById(response.sessionId()).orElseThrow();
        assertThat(session.getKnowledgeBaseId()).isEqualTo(knowledgeBaseId);
        assertThat(session.getTitle()).isEqualTo(QUESTION);
        assertThat(countMessages(response.sessionId(), MessageRole.USER)).isEqualTo(1);
        assertThat(countMessages(response.sessionId(), MessageRole.ASSISTANT)).isEqualTo(1);
        assertThat(citedChunkIdOfAssistant(response.sessionId())).isEqualTo("1001");
    }

    @Test
    void ungroundedAnswerHasNoCitationsAndForcedDisclaimer() {
        when(vectorSearchService.searchMulti(knowledgeBaseId, QUESTION, null, null)).thenReturn(List.of());
        when(llmGateway.chat(any(), any(), any())).thenReturn(new ChatResult("红烧肉要先焯水", "deepseek-chat", false));

        RagChatResponse response = ragChatService.chat(
                ragChatService.prepare(knowledgeBaseId, new RagChatRequest(QUESTION, null), 1L));

        assertThat(response.grounded()).isFalse();
        assertThat(response.citations()).isEmpty();
        assertThat(response.answer()).contains("知识库未覆盖")
                .contains("以上为模型通用知识，仅供参考");
        assertThat(citedJsonArrayLength(response.sessionId())).isEqualTo(0);
    }

    /** D97：检索命中但模型自述「资料未覆盖」时，grounded 必须降级、引用清空、正文去编号。 */
    @Test
    void downgradesGroundedWhenAnswerDeclaresKnowledgeBaseNotCovered() {
        stubHits(knowledgeBaseId, QUESTION);
        when(llmGateway.chat(any(), any(), any())).thenReturn(new ChatResult(
                "【结论】量子计算 Shor 算法复杂度——知识库未覆盖本题的直接答案（模型知识，资料未覆盖）。\n"
                        + "【资料】最接近的资料：[1] CSMA/CD 载波监听；[2] 碰撞后退避。",
                "deepseek-chat", false));

        RagChatResponse response = ragChatService.chat(
                ragChatService.prepare(knowledgeBaseId, new RagChatRequest(QUESTION, null), 1L));

        assertThat(response.grounded()).isFalse();
        assertThat(response.citations()).isEmpty();
        assertThat(response.answer()).contains("知识库未覆盖")
                .doesNotContain("[1]").doesNotContain("[2]");
        assertThat(citedJsonArrayLength(response.sessionId())).isZero();
    }

    /** D114：局部补充「（模型知识，资料未覆盖）」但【结论】已引用资料时，不再一票否决（保留 grounded 与引用）。 */
    @Test
    void keepsGroundedWhenOnlyPartialSubAnswerDeclaredNotCovered() {
        stubHits(knowledgeBaseId, QUESTION);
        when(llmGateway.chat(any(), any(), any())).thenReturn(new ChatResult(
                "【结论】\n- 图 G = (V, E)：V 是顶点、E 是边 [1]。\n"
                        + "- 它的“作用”在资料里体现为多对多逻辑结构 [1]；资料未展开讲具体应用场景（模型知识，资料未覆盖）。\n"
                        + "【资料】[1] 图的基本概念与术语。\n【讲解】图就是点加连线（举例，非资料原文）。",
                "deepseek-chat", false));

        RagChatResponse response = ragChatService.chat(
                ragChatService.prepare(knowledgeBaseId, new RagChatRequest(QUESTION, null), 1L));

        assertThat(response.grounded()).isTrue();
        assertThat(response.citations()).hasSize(2);
        assertThat(response.answer()).contains("[1]")
                .doesNotContain("【知识库未覆盖，以上为模型通用知识，仅供参考】");
        assertThat(citedJsonArrayLength(response.sessionId())).isEqualTo(2);
    }

    @Test
    void continuationInjectsRecentHistoryBeforeCurrentQuestion() {
        stubHits(knowledgeBaseId, QUESTION);
        when(llmGateway.chat(any(), any(), any())).thenReturn(new ChatResult("第一轮回答", "deepseek-chat", false));
        RagChatResponse first = ragChatService.chat(
                ragChatService.prepare(knowledgeBaseId, new RagChatRequest(QUESTION, null), 1L));

        String followUp = "那二进制退避呢";
        stubHits(knowledgeBaseId, followUp);
        when(llmGateway.chat(any(), any(), any())).thenReturn(new ChatResult("第二轮回答", "deepseek-chat", false));
        RagChatResponse second = ragChatService.chat(
                ragChatService.prepare(knowledgeBaseId,
                        new RagChatRequest(followUp, first.sessionId()), 1L));

        ArgumentCaptor<ChatRequest> captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llmGateway, times(2)).chat(any(), captor.capture(), any());
        ChatRequest secondRequest = captor.getAllValues().get(1);
        assertThat(secondRequest.history()).extracting(ChatTurn::role)
                .containsExactly("user", "assistant");
        assertThat(secondRequest.history()).extracting(ChatTurn::content)
                .containsExactly(QUESTION, "第一轮回答");
        assertThat(secondRequest.userPrompt()).contains(followUp);
        assertThat(second.sessionId()).isEqualTo(first.sessionId());
    }

    @Test
    void followUpQuizRequestRetrievesPreviousTopicAndPassesTopicHint() {
        String topic = "进程和线程有什么区别";
        String followUp = "请出一个简单的选择题，内容围绕刚刚说的事情";
        stubHits(knowledgeBaseId, topic);
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult("进程是资源分配的基本单位[1]", "deepseek-chat", false));
        RagChatResponse first = ragChatService.chat(
                ragChatService.prepare(knowledgeBaseId, new RagChatRequest(topic, null), 1L));

        when(vectorSearchService.searchMulti(knowledgeBaseId, topic, null, null)).thenReturn(List.of(
                new SearchResultResponse(2001L, 300L, "408-操作系统-进程与线程.md",
                        "进程是资源分配的基本单位，线程是CPU调度的基本单位", 0.82)));
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult("题目：……\n答案：A", "deepseek-chat", false));
        ragChatService.chat(ragChatService.prepare(knowledgeBaseId,
                new RagChatRequest(followUp, first.sessionId()), 1L));

        // 检索必须用「上一轮主题」而不是「请出一道选择题」这句泛化指令（首轮 + 追问共 2 次）
        verify(vectorSearchService, times(2)).searchMulti(knowledgeBaseId, topic, null, null);
        verify(vectorSearchService, never()).searchMulti(knowledgeBaseId, followUp, null, null);

        ArgumentCaptor<ChatRequest> captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llmGateway, times(2)).chat(any(), captor.capture(), any());
        ChatRequest secondRequest = captor.getAllValues().get(1);
        assertThat(secondRequest.userPrompt())
                .contains("上文主题：" + topic)
                .contains("问题：" + followUp)
                .contains("进程是资源分配的基本单位");
        assertThat(secondRequest.history()).extracting(ChatTurn::content)
                .containsExactly(topic, "进程是资源分配的基本单位[1]");
    }

    @Test
    void rejectsSessionFromAnotherKnowledgeBase() {
        stubHits(knowledgeBaseId, QUESTION);
        when(llmGateway.chat(any(), any(), any())).thenReturn(new ChatResult("回答", "deepseek-chat", false));
        RagChatResponse first = ragChatService.chat(
                ragChatService.prepare(knowledgeBaseId, new RagChatRequest(QUESTION, null), 1L));

        assertThatThrownBy(() -> ragChatService.prepare(otherKnowledgeBaseId,
                new RagChatRequest(QUESTION, first.sessionId()), 1L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("该会话不属于当前知识库");
    }

    @Test
    void rejectsBlankAndOverlongQuestion() {
        assertThatThrownBy(() -> ragChatService.prepare(knowledgeBaseId,
                new RagChatRequest("   ", null), 1L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("问题不能为空");

        String overlong = "问".repeat(2001);
        assertThatThrownBy(() -> ragChatService.prepare(knowledgeBaseId,
                new RagChatRequest(overlong, null), 1L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("问题过长，最多 2000 字");
    }

    @Test
    void rejectsUnknownSession() {
        assertThatThrownBy(() -> ragChatService.prepare(knowledgeBaseId,
                new RagChatRequest(QUESTION, 999_999L), 1L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("资源不存在");
    }

    @Test
    void modelFailureKeepsUserMessageAndPersistsErrorAssistant() {
        stubHits(knowledgeBaseId, QUESTION);
        when(llmGateway.chat(any(), any(), any())).thenThrow(new ChatException("启用大模型必须配置 LLM_API_KEY"));

        RagChatPreparation preparation = ragChatService.prepare(
                knowledgeBaseId, new RagChatRequest(QUESTION, null), 1L);
        assertThatThrownBy(() -> ragChatService.chat(preparation))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("LLM_API_KEY");

        // 提问保留 + 一条 error=true 的助手消息留痕：刷新历史能看到“这次生成失败”
        assertThat(countMessages(preparation.sessionId(), MessageRole.USER)).isEqualTo(1);
        assertThat(countMessages(preparation.sessionId(), MessageRole.ASSISTANT)).isEqualTo(1);
        assertThat(countErrorMessages(preparation.sessionId())).isEqualTo(1);
        assertThat(errorContentOf(preparation.sessionId()))
                .contains("LLM_API_KEY");

        // 错误消息不能混进下一轮多轮上下文
        assertThat(chatMessageJdbcRepository.findRecent(preparation.sessionId(), 10))
                .extracting(ChatMessageJdbcRepository.StoredMessage::role)
                .containsExactly("USER");
    }

    @Test
    void streamFailureAlsoPersistsErrorAssistant() {
        stubHits(knowledgeBaseId, QUESTION);
        when(llmGateway.chatStream(any(), any(), any(), any()))
                .thenThrow(new ChatException("上游流式连接中断"));

        RagChatPreparation preparation = ragChatService.prepare(
                knowledgeBaseId, new RagChatRequest(QUESTION, null), 1L);
        assertThatThrownBy(() -> ragChatService.streamAnswer(preparation, delta -> { }))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("流式连接中断");

        assertThat(countErrorMessages(preparation.sessionId())).isEqualTo(1);
        assertThat(errorContentOf(preparation.sessionId())).contains("流式连接中断");
    }

    @Test
    void failedRetrievalDoesNotLeaveOrphanSession() {
        String uniqueQuestion = "F7-orphan-" + UUID.randomUUID();
        when(vectorSearchService.searchMulti(knowledgeBaseId, uniqueQuestion, null, null))
                .thenThrow(new IllegalStateException("向量模型不可用"));

        assertThatThrownBy(() -> ragChatService.prepare(knowledgeBaseId,
                new RagChatRequest(uniqueQuestion, null), 1L))
                .isInstanceOf(IllegalStateException.class);

        Long sessions = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM chat_session WHERE title = ?", Long.class, uniqueQuestion);
        assertThat(sessions).isZero();
    }

    private void stubHits(long kbId, String question) {
        when(vectorSearchService.searchMulti(kbId, question, null, null)).thenReturn(List.of(
                new SearchResultResponse(1001L, 247L, "408-计算机网络.md",
                        "CSMA/CD 是载波监听多点接入/碰撞检测协议", 0.75),
                new SearchResultResponse(1002L, 247L, "408-计算机网络.md",
                        "碰撞后随机退避重发", 0.61)));
    }

    private long createKnowledgeBase(String prefix) {
        return knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, prefix + "-" + UUID.randomUUID(), "F7 问答测试临时库")).getId();
    }

    private long countMessages(Long sessionId, MessageRole role) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM chat_message WHERE session_id = ? AND role = ?",
                Long.class, sessionId, role.name());
        return count == null ? 0 : count;
    }

    private String citedChunkIdOfAssistant(Long sessionId) {
        return jdbcTemplate.queryForObject("""
                SELECT cited_chunks->0->>'chunkId' FROM chat_message
                WHERE session_id = ? AND role = 'ASSISTANT'
                """, String.class, sessionId);
    }

    private int citedJsonArrayLength(Long sessionId) {
        Integer length = jdbcTemplate.queryForObject("""
                SELECT jsonb_array_length(cited_chunks) FROM chat_message
                WHERE session_id = ? AND role = 'ASSISTANT'
                """, Integer.class, sessionId);
        return length == null ? -1 : length;
    }

    private long countErrorMessages(Long sessionId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM chat_message WHERE session_id = ? AND error",
                Long.class, sessionId);
        return count == null ? 0 : count;
    }

    private String errorContentOf(Long sessionId) {
        return jdbcTemplate.queryForObject("""
                SELECT content FROM chat_message
                WHERE session_id = ? AND role = 'ASSISTANT' AND error
                """, String.class, sessionId);
    }
}
