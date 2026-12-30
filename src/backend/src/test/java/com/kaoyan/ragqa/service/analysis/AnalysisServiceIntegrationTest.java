package com.kaoyan.ragqa.service.analysis;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.AnalysisRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.service.retrieval.VectorSearchService;
import com.kaoyan.ragqa.web.dto.AnalysisConfirmRequest;
import com.kaoyan.ragqa.web.dto.AnalysisConfirmResponse;
import com.kaoyan.ragqa.web.dto.AnalysisDetailResponse;
import com.kaoyan.ragqa.web.dto.AnalysisHistoryPageResponse;
import com.kaoyan.ragqa.web.dto.AnalysisRequest;
import com.kaoyan.ragqa.web.dto.AnalysisResponse;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 外部问答分析写路径：真实 PostgreSQL + Mock 检索/模型。
 *
 * 最重要的断言是「预览不写薄弱点、确认才写」，这是 G3 决策门的可执行证据（DECISIONS D17）。
 */
@SpringBootTest
@Transactional
class AnalysisServiceIntegrationTest {

    private static final long USER_ID = 1L;
    private static final String TAG = "差错控制";
    private static final String ZERO_VECTOR = "[" + "0,".repeat(511) + "0]";

    private static final LlmConfig LLM_CONFIG = new LlmConfig(
            "deepseek", "https://api.deepseek.com", "test-key", "deepseek-chat", null, null);
    private static final ResolvedLlmConfig RESOLVED_CONFIG =
            new ResolvedLlmConfig(null, "测试档案", LLM_CONFIG, null, null);

    private static final String ERROR_JSON = """
            {"summary":"外部回答把 CSMA/CD 与 CSMA/CA 的适用场景写反了，需要按资料纠正。",
             "items":[{"claim":"CSMA/CD 用于无线局域网","verdict":"ERROR",
               "sourceQuote":"CSMA/CD 用于半双工共享式以太网","citationIndex":1,
               "correction":"CSMA/CD 用于半双工共享式以太网；CSMA/CA 才用于无线局域网。",
               "tag":"3.4 差错控制","chapterPath":"第3章 数据链路层 > 3.4 差错控制"}],
             "userAnswerComment":"你的作答没有提到共享介质这个前提。"}""";

    private static final String TWO_ERRORS_SAME_TAG_JSON = """
            {"summary":"外部回答有两处与资料冲突，都落在差错控制同一节。",
             "items":[
               {"claim":"CSMA/CD 用于无线局域网","verdict":"ERROR",
                "sourceQuote":"CSMA/CD 用于半双工共享式以太网","citationIndex":1,
                "correction":"CSMA/CD 用于半双工共享式以太网。",
                "tag":"3.4 差错控制"},
               {"claim":"CSMA/CA 用于有线局域网","verdict":"ERROR",
                "sourceQuote":"CSMA/CA 用于无线局域网","citationIndex":1,
                "correction":"CSMA/CA 用于无线局域网。",
                "tag":"3.4 差错控制"}
             ]}""";

    private static final String CORRECT_JSON = """
            {"summary":"外部回答与资料一致。",
             "items":[{"claim":"CSMA/CA 用于无线局域网","verdict":"CORRECT",
               "sourceQuote":"CSMA/CA 用于无线局域网","citationIndex":1,
               "tag":"3.4 差错控制"}]}""";

    @Autowired
    private AnalysisService analysisService;

    @Autowired
    private AnalysisRepository analysisRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private VectorSearchService vectorSearchService;

    @MockitoBean
    private LlmGateway llmGateway;

    @MockitoBean
    private LlmConfigResolver llmConfigResolver;

    private long knowledgeBaseId;
    private long otherUserId;

    @BeforeEach
    void setUp() {
        when(llmConfigResolver.resolve(USER_ID)).thenReturn(RESOLVED_CONFIG);
        otherUserId = jdbcTemplate.queryForObject("""
                INSERT INTO app_user(username, password_hash, display_name, role)
                VALUES (?, '!', 'F13 他人', 'USER')
                RETURNING id
                """, Long.class, "f13-other-" + UUID.randomUUID());
        knowledgeBaseId = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                USER_ID, "F13-analysis-" + UUID.randomUUID(), "分析测试临时库")).getId();
        long documentId = jdbcTemplate.queryForObject("""
                INSERT INTO document(knowledge_base_id, file_name, storage_path, status)
                VALUES (?, '第3章 数据链路层.md', '/tmp/f13-analysis-test.md', 'INDEXED')
                RETURNING id
                """, Long.class, knowledgeBaseId);
        jdbcTemplate.update("""
                INSERT INTO chunk(document_id, knowledge_base_id, chunk_index, raw_text, embedding)
                VALUES (?, ?, 0, ?, ?::vector)
                """, documentId, knowledgeBaseId,
                "第3章 数据链路层 > 3.4 差错控制\n"
                        + "CSMA/CD 用于半双工共享式以太网，CSMA/CA 用于无线局域网。",
                ZERO_VECTOR);
        when(vectorSearchService.searchCore(eq(knowledgeBaseId), anyString(), anyInt()))
                .thenReturn(List.of(new SearchResultResponse(
                        1L, documentId, "第3章 数据链路层.md",
                        "第3章 数据链路层 > 3.4 差错控制\n"
                                + "CSMA/CD 用于半双工共享式以太网，CSMA/CA 用于无线局域网。",
                        0.93)));
    }

    @Test
    void previewPersistsRecordWithoutTouchingWeakPoints() {
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult(ERROR_JSON, "deepseek-chat", false));

        AnalysisResponse response = analysisService.analyze(USER_ID, request());

        assertThat(response.analysisId()).isPositive();
        assertThat(response.status()).isEqualTo("PREVIEW");
        assertThat(response.verdict()).isEqualTo("HAS_ERROR");
        assertThat(response.items()).singleElement().satisfies(item -> {
            assertThat(item.claim()).isEqualTo("CSMA/CD 用于无线局域网");
            assertThat(item.sourceQuote()).isEqualTo("CSMA/CD 用于半双工共享式以太网");
            assertThat(item.correction()).contains("CSMA/CA");
            assertThat(item.tag()).isEqualTo(TAG);
        });
        assertThat(response.citations()).singleElement()
                .satisfies(citation -> assertThat(citation.index()).isEqualTo(1));

        Integer records = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM analysis_record
                WHERE id = ? AND user_id = ? AND status = 'PREVIEW'
                """, Integer.class, response.analysisId(), USER_ID);
        assertThat(records).isEqualTo(1);

        Integer weakPoints = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM weak_point
                WHERE user_id = ? AND knowledge_base_id = ? AND tag = ?
                """, Integer.class, USER_ID, knowledgeBaseId, TAG);
        assertThat(weakPoints).isZero();
        verify(llmGateway, times(1)).chat(any(), any(), any());
    }

    @Test
    void allowsShortTopicQuestionLikeProcessWhat() {
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult(CORRECT_JSON, "deepseek-chat", false));
        String external = "进程（Process）是操作系统对正在运行的程序的一种抽象，"
                + "程序是静态的代码文件，进程是动态的执行实例。";

        AnalysisResponse response = analysisService.analyze(USER_ID,
                new AnalysisRequest(knowledgeBaseId, "进程是什么", external, null, null));

        assertThat(response.analysisId()).isPositive();
        String savedQuestion = jdbcTemplate.queryForObject(
                "SELECT question_text FROM analysis_record WHERE id = ?", String.class,
                response.analysisId());
        assertThat(savedQuestion).isEqualTo("进程是什么");
    }

    @Test
    void confirmWritesWeakPointWithWrongSemantics() {
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult(ERROR_JSON, "deepseek-chat", false));
        AnalysisResponse analysis = analysisService.analyze(USER_ID, request());

        AnalysisConfirmResponse confirmed = analysisService.confirm(
                USER_ID, analysis.analysisId(), new AnalysisConfirmRequest(List.of(0)));

        assertThat(confirmed.alreadyConfirmed()).isFalse();
        assertThat(confirmed.confirmedCount()).isEqualTo(1);
        assertThat(confirmed.weakPoints()).singleElement().satisfies(point -> {
            assertThat(point.tag()).isEqualTo(TAG);
            assertThat(point.mastery()).isZero();
            assertThat(point.wrongCount()).isEqualTo(1);
            assertThat(point.correctCount()).isZero();
            assertThat(point.nextReviewAt()).isBetween(
                    Instant.now().plus(1, ChronoUnit.DAYS).minusSeconds(60),
                    Instant.now().plus(1, ChronoUnit.DAYS).plusSeconds(60));
        });

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM analysis_record WHERE id = ?", String.class,
                analysis.analysisId());
        assertThat(status).isEqualTo("CONFIRMED");
    }

    @Test
    void confirmRejectsWhenNoErrorSelected() {
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult(CORRECT_JSON, "deepseek-chat", false));
        AnalysisResponse analysis = analysisService.analyze(USER_ID, request());
        assertThat(analysis.items()).singleElement()
                .satisfies(item -> assertThat(item.verdict()).isEqualTo("CORRECT"));

        assertThatThrownBy(() -> analysisService.confirm(
                USER_ID, analysis.analysisId(), new AnalysisConfirmRequest(List.of(0))))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getReason()).contains("没有可写入");
                });

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM analysis_record WHERE id = ?", String.class,
                analysis.analysisId());
        assertThat(status).isEqualTo("PREVIEW");
    }

    @Test
    void confirmAggregatesSameTagErrorsOnce() {
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult(TWO_ERRORS_SAME_TAG_JSON, "deepseek-chat", false));
        AnalysisResponse analysis = analysisService.analyze(USER_ID, request());
        assertThat(analysis.items()).hasSize(2);

        AnalysisConfirmResponse confirmed = analysisService.confirm(
                USER_ID, analysis.analysisId(), new AnalysisConfirmRequest(List.of(0, 1)));

        assertThat(confirmed.confirmedCount()).isEqualTo(1);
        Integer wrongCount = jdbcTemplate.queryForObject("""
                SELECT wrong_count FROM weak_point
                WHERE user_id = ? AND knowledge_base_id = ? AND tag = ?
                """, Integer.class, USER_ID, knowledgeBaseId, TAG);
        assertThat(wrongCount).isEqualTo(1);
    }

    @Test
    void confirmIsIdempotent() {
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult(ERROR_JSON, "deepseek-chat", false));
        AnalysisResponse analysis = analysisService.analyze(USER_ID, request());
        analysisService.confirm(USER_ID, analysis.analysisId(),
                new AnalysisConfirmRequest(List.of(0)));

        AnalysisConfirmResponse second = analysisService.confirm(
                USER_ID, analysis.analysisId(), new AnalysisConfirmRequest(List.of(0)));

        assertThat(second.alreadyConfirmed()).isTrue();
        assertThat(second.confirmedCount()).isZero();
        Integer wrongCount = jdbcTemplate.queryForObject("""
                SELECT wrong_count FROM weak_point
                WHERE user_id = ? AND knowledge_base_id = ? AND tag = ?
                """, Integer.class, USER_ID, knowledgeBaseId, TAG);
        assertThat(wrongCount).isEqualTo(1);
    }

    @Test
    void hidesForeignAnalysisBehindNotFound() {
        Long foreignId = analysisRepository.insert(new AnalysisRepository.NewAnalysis(
                otherUserId, knowledgeBaseId, "别人的题目内容", "别人的待判定内容", null, null,
                "NOT_COVERED", "这条记录属于另一个用户，不能确认。", "[]", "[]",
                null, "1", null, "test-model"));

        assertThatThrownBy(() -> analysisService.confirm(
                USER_ID, foreignId, new AnalysisConfirmRequest(List.of(0))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void confirmStoresSnapshotThatStaysSeparateFromLiveWeakPoint() {
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult(ERROR_JSON, "deepseek-chat", false));
        AnalysisResponse analysis = analysisService.analyze(USER_ID, request());
        analysisService.confirm(USER_ID, analysis.analysisId(),
                new AnalysisConfirmRequest(List.of(0)));

        AnalysisHistoryPageResponse history = analysisService.listHistory(
                USER_ID, knowledgeBaseId, 1, 10);
        assertThat(history.total()).isEqualTo(1);
        assertThat(history.items()).singleElement().satisfies(item -> {
            assertThat(item.analysisId()).isEqualTo(analysis.analysisId());
            assertThat(item.status()).isEqualTo("CONFIRMED");
            assertThat(item.verdict()).isEqualTo("HAS_ERROR");
            assertThat(item.itemCount()).isEqualTo(1);
            assertThat(item.confirmedCount()).isEqualTo(1);
            assertThat(item.knowledgeBaseName()).startsWith("F13-analysis-");
        });

        // 之后刷题把 mastery 改成 5：分析历史里的确认快照仍是当时的值
        jdbcTemplate.update("""
                UPDATE weak_point SET mastery = 5
                WHERE user_id = ? AND knowledge_base_id = ? AND tag = ?
                """, USER_ID, knowledgeBaseId, TAG);

        AnalysisDetailResponse detail = analysisService.detail(USER_ID, analysis.analysisId());
        assertThat(detail.question()).isEqualTo("CSMA/CD 的适用场景是什么？");
        assertThat(detail.externalAnswer()).contains("无线网卡会做冲突检测");
        assertThat(detail.userAnswer()).isEqualTo("共享介质。");
        assertThat(detail.note()).isEqualTo("这是某个 AI 的回答");
        assertThat(detail.items()).singleElement()
                .satisfies(item -> assertThat(item.tag()).isEqualTo(TAG));
        assertThat(detail.confirmedItems()).singleElement().satisfies(point -> {
            assertThat(point.tag()).isEqualTo(TAG);
            assertThat(point.mastery()).isZero();
            assertThat(point.wrongCount()).isEqualTo(1);
        });
    }

    @Test
    void historyDeleteRemovesRecordButKeepsWeakPointAndHidesForeignRecords() {
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult(ERROR_JSON, "deepseek-chat", false));
        AnalysisResponse analysis = analysisService.analyze(USER_ID, request());
        analysisService.confirm(USER_ID, analysis.analysisId(),
                new AnalysisConfirmRequest(List.of(0)));

        analysisService.deleteHistory(USER_ID, analysis.analysisId());

        assertThat(analysisService.listHistory(USER_ID, knowledgeBaseId, 1, 10).total()).isZero();
        Integer weakPoints = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM weak_point
                WHERE user_id = ? AND knowledge_base_id = ? AND tag = ?
                """, Integer.class, USER_ID, knowledgeBaseId, TAG);
        assertThat(weakPoints).isEqualTo(1);

        Long foreignId = analysisRepository.insert(new AnalysisRepository.NewAnalysis(
                otherUserId, knowledgeBaseId, "别人的题目内容", "别人的待判定内容", null, null,
                "NOT_COVERED", "这条记录属于另一个用户。", "[]", "[]",
                null, "1", null, "test-model"));
        assertThatThrownBy(() -> analysisService.detail(USER_ID, foreignId))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> analysisService.deleteHistory(USER_ID, foreignId))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(analysisService.listHistory(USER_ID, knowledgeBaseId, 1, 10).total()).isZero();
    }

    @Test
    void historyRejectsInvalidPagingAndForeignKnowledgeBase() {
        assertThatThrownBy(() -> analysisService.listHistory(USER_ID, knowledgeBaseId, 0, 10))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> analysisService.listHistory(USER_ID, knowledgeBaseId, 1, 51))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        long foreignKbId = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                otherUserId, "F13-foreign-" + UUID.randomUUID(), "别人的库")).getId();
        assertThatThrownBy(() -> analysisService.listHistory(USER_ID, foreignKbId, 1, 10))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void emptyRetrievalShortCircuitsWithoutCallingModel() {
        when(vectorSearchService.searchCore(eq(knowledgeBaseId), anyString(), anyInt()))
                .thenReturn(List.of());

        AnalysisResponse response = analysisService.analyze(USER_ID, request());

        assertThat(response.verdict()).isEqualTo("NOT_COVERED");
        assertThat(response.items()).isEmpty();
        assertThat(response.citations()).isEmpty();
        assertThat(response.summary()).contains("未检索到");
        verify(llmGateway, never()).chat(any(), any(), any());
    }

    @Test
    void invalidJsonTriggersOneRepair() {
        when(llmGateway.chat(any(), any(), any()))
                .thenReturn(new ChatResult("抱歉，我无法分析这段内容。", "deepseek-chat", false))
                .thenReturn(new ChatResult(ERROR_JSON, "deepseek-chat", false));

        AnalysisResponse response = analysisService.analyze(USER_ID, request());

        assertThat(response.verdict()).isEqualTo("HAS_ERROR");
        verify(llmGateway, times(2)).chat(any(), any(), any());
    }

    @Test
    void rejectsForeignKnowledgeBase() {
        long foreignKbId = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                otherUserId, "F13-foreign-" + UUID.randomUUID(), "别人的库")).getId();
        AnalysisRequest request = new AnalysisRequest(foreignKbId,
                "CSMA/CD 的适用场景是什么？", "CSMA/CD 用于无线局域网。", "", "");

        assertThatThrownBy(() -> analysisService.analyze(USER_ID, request))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private AnalysisRequest request() {
        return new AnalysisRequest(knowledgeBaseId,
                "CSMA/CD 的适用场景是什么？",
                "CSMA/CD 用于无线局域网，所以无线网卡会做冲突检测。",
                "共享介质。", "这是某个 AI 的回答");
    }
}
