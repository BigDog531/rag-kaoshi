package com.kaoyan.ragqa.service.quiz;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.repository.QuizRepository;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.web.dto.QuizGenerateRequest;
import com.kaoyan.ragqa.web.dto.QuizGenerationJobResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 出题门面：鉴权、配置、资料就绪、唯一 RUNNING 与线程池拒绝的边界。 */
@SpringBootTest
@Transactional
class QuizGenerationServiceTest {

    private static final long USER_ID = 1L;
    private static final long OTHER_USER_ID = 2L;
    private static final String ZERO_VECTOR = "[" + "0,".repeat(511) + "0]";

    @Autowired
    private QuizGenerationService service;

    @Autowired
    private QuizRepository quizRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private LlmConfigResolver llmConfigResolver;

    @MockitoBean
    private QuizGenerationRunner runner;

    private long knowledgeBaseId;

    @BeforeEach
    void setUp() {
        quizRepository.markRunningFailedForUser(USER_ID, "测试清理");
        knowledgeBaseId = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                USER_ID, "F12-generate-" + UUID.randomUUID(), "出题门面测试临时库")).getId();
    }

    @Test
    void startsJobAndReturnsRunningForIndexedKnowledgeBase() {
        insertIndexedChunk();
        stubConfig();

        QuizGenerationJobResponse response =
                service.start(USER_ID, new QuizGenerateRequest(knowledgeBaseId, 10));

        assertThat(response.jobId()).isPositive();
        assertThat(response.status()).isEqualTo("RUNNING");
        assertThat(response.requestedCount()).isEqualTo(10);
        assertThat(response.generatedCount()).isZero();
        verify(runner).run(eq(response.jobId()), eq(USER_ID), eq(knowledgeBaseId), any(), eq(10));
    }

    @Test
    void defaultsToTenQuestionsWhenCountMissing() {
        insertIndexedChunk();
        stubConfig();

        QuizGenerationJobResponse response =
                service.start(USER_ID, new QuizGenerateRequest(knowledgeBaseId, null));

        assertThat(response.requestedCount()).isEqualTo(10);
    }

    @Test
    void rejectsCountAboveLimitWithoutTouchingDatabase() {
        insertIndexedChunk();
        stubConfig();

        assertThatThrownBy(() -> service.start(USER_ID, new QuizGenerateRequest(knowledgeBaseId, 11)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        verify(runner, never()).run(anyLong(), anyLong(), anyLong(), any(), anyInt());
    }

    @Test
    void rejectsWhenNoModelProfileConfigured() {
        insertIndexedChunk();
        when(llmConfigResolver.resolve(USER_ID)).thenThrow(
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先配置大模型档案"));

        assertThatThrownBy(() -> service.start(USER_ID, new QuizGenerateRequest(knowledgeBaseId, 5)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void rejectsWhenKnowledgeBaseHasNoIndexedChunks() {
        stubConfig();

        assertThatThrownBy(() -> service.start(USER_ID, new QuizGenerateRequest(knowledgeBaseId, 5)))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getReason()).contains("还没有已入库的资料");
                });
    }

    @Test
    void rejectsSecondJobWhileOneIsRunning() {
        insertIndexedChunk();
        stubConfig();
        quizRepository.insertJob(USER_ID, knowledgeBaseId, 10);

        assertThatThrownBy(() -> service.start(USER_ID, new QuizGenerateRequest(knowledgeBaseId, 10)))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getReason()).contains("已有出题任务在运行");
                });
    }

    @Test
    void hidesOtherUsersKnowledgeBaseBehindNotFound() {
        insertIndexedChunk();
        stubConfig();

        assertThatThrownBy(() -> service.start(OTHER_USER_ID,
                new QuizGenerateRequest(knowledgeBaseId, 5)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void hidesOtherUsersJobBehindNotFound() {
        insertIndexedChunk();
        stubConfig();
        QuizGenerationJobResponse response =
                service.start(USER_ID, new QuizGenerateRequest(knowledgeBaseId, 5));

        assertThatThrownBy(() -> service.getJob(OTHER_USER_ID, response.jobId()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private void stubConfig() {
        when(llmConfigResolver.resolve(USER_ID)).thenReturn(new ResolvedLlmConfig(
                99L, "测试档案",
                new LlmConfig("openai-compatible", "http://localhost:9999", "sk-test",
                        "test-model", 0.2, 512),
                BigDecimal.ZERO, BigDecimal.ZERO));
    }

    private void insertIndexedChunk() {
        Long documentId = jdbcTemplate.queryForObject("""
                INSERT INTO document(knowledge_base_id, file_name, storage_path, status)
                VALUES (?, '进程管理.md', '/tmp/f12-generate-test.md', 'INDEXED')
                RETURNING id
                """, Long.class, knowledgeBaseId);
        jdbcTemplate.update("""
                INSERT INTO chunk(document_id, knowledge_base_id, chunk_index, raw_text, embedding)
                VALUES (?, ?, 0, ?, ?::vector)
                """, documentId, knowledgeBaseId,
                "第1章 操作系统 > 1.2 进程管理\n进程是资源分配的基本单位，线程是 CPU 调度的基本单位。",
                ZERO_VECTOR);
    }
}
