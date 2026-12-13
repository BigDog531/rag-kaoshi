package com.kaoyan.ragqa.service.quiz;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.repository.QuizRepository;
import com.kaoyan.ragqa.service.llm.ChatModel;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.ChatUsage;
import com.kaoyan.ragqa.service.llm.ChatException;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.service.embedding.EmbeddingException;
import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 出题执行器：真实走库、只 mock 模型，验证「引用校验 → 一次修复 → 去重 → 部分成功」的完整链路。
 * 不用 @Transactional：LlmUsageRecorder 使用 REQUIRES_NEW，流水必须手工清理；
 * 同时可以让任务生命周期像生产一样真实提交。
 */
@SpringBootTest
class QuizGenerationRunnerTest {

    private static final long USER_ID = 1L;
    private static final String ZERO_VECTOR = "[" + "0,".repeat(511) + "0]";
    private static final String RAW_TEXT = """
            第2章 进程管理 > 2.3 线程
            线程是 CPU 调度的基本单位，进程是资源分配的基本单位。同一进程内的线程共享地址空间，线程切换不需要切换页表。
            进程拥有独立的虚拟地址空间，线程只拥有栈和寄存器上下文。进程间通信需要借助操作系统提供的机制。
            线程间通信可以直接读写共享变量，但需要同步保护。一个进程可以包含多个线程，线程是处理器调度的基本单位。
            """;

    @Autowired
    private QuizGenerationRunner runner;

    @Autowired
    private QuizRepository quizRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ChatModel chatModel;

    /** 考点检索先走向量；这里固定抛错，顺带验证「Embedding 不可用 → 关键词兜底」的降级路径。 */
    @MockitoBean
    private EmbeddingService embeddingService;

    private long knowledgeBaseId;
    private long chunkId;

    @BeforeEach
    void setUp() {
        quizRepository.markRunningFailedForUser(USER_ID, "测试清理");
        when(embeddingService.embed(any())).thenThrow(new EmbeddingException("测试环境不加载本地模型"));
        knowledgeBaseId = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                USER_ID, "F12-runner-" + UUID.randomUUID(), "出题执行器测试临时库")).getId();
        chunkId = insertChunk(0, RAW_TEXT);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM llm_usage WHERE user_id = ? AND call_type = 'QUIZ_GENERATE'", USER_ID);
        jdbcTemplate.update("DELETE FROM quiz_generation_job WHERE knowledge_base_id = ?", knowledgeBaseId);
        jdbcTemplate.update("DELETE FROM quiz_question WHERE knowledge_base_id = ?", knowledgeBaseId);
        jdbcTemplate.update("DELETE FROM chunk WHERE knowledge_base_id = ?", knowledgeBaseId);
        jdbcTemplate.update("DELETE FROM document WHERE knowledge_base_id = ?", knowledgeBaseId);
        jdbcTemplate.update("DELETE FROM knowledge_base WHERE id = ?", knowledgeBaseId);
    }

    @Test
    void generatesQuestionWithVerifiedQuoteAndSnapshot() {
        when(chatModel.chat(any(ChatRequest.class), any(LlmConfig.class)))
                .thenReturn(result(validJson("线程是 CPU 调度的基本单位", STEM)));
        long jobId = quizRepository.insertJob(USER_ID, knowledgeBaseId, 1);

        runner.runSync(jobId, USER_ID, knowledgeBaseId, config(), 1);

        QuizRepository.JobRow job = quizRepository.findJob(jobId).orElseThrow();
        assertThat(job.status()).isEqualTo("SUCCEEDED");
        assertThat(job.generatedCount()).isEqualTo(1);
        assertThat(job.failedCount()).isZero();
        assertThat(job.errorMessage()).isNull();
        assertThat(job.finishedAt()).isNotNull();

        QuizRepository.QuestionRow question =
                quizRepository.listUnansweredQuestions(USER_ID, knowledgeBaseId, 5).get(0);
        assertThat(question.stem()).isEqualTo(STEM);
        assertThat(question.correctOption()).isEqualTo("A");
        assertThat(question.sourceChunkId()).isEqualTo(chunkId);
        assertThat(question.sourceFileName()).isEqualTo("进程管理.md");
        assertThat(question.sourceQuote()).isEqualTo("线程是 CPU 调度的基本单位");
        assertThat(question.optionsJson()).contains("\"key\"").contains("\"A\"").contains("资源分配");
        assertThat(question.promptVersion()).isEqualTo(QuizPromptBuilder.PROMPT_VERSION);
        assertThat(question.model()).isEqualTo("test-model");
        verify(chatModel, times(1)).chat(any(ChatRequest.class), any(LlmConfig.class));
    }

    @Test
    void retriesOnceWithReasonThenFailsWhenQuoteStillFabricated() {
        when(chatModel.chat(any(ChatRequest.class), any(LlmConfig.class)))
                .thenReturn(result(validJson("线程切换需要切换页表", STEM)));
        long jobId = quizRepository.insertJob(USER_ID, knowledgeBaseId, 1);

        runner.runSync(jobId, USER_ID, knowledgeBaseId, config(), 1);

        QuizRepository.JobRow job = quizRepository.findJob(jobId).orElseThrow();
        assertThat(job.status()).isEqualTo("FAILED");
        assertThat(job.generatedCount()).isZero();
        assertThat(job.failedCount()).isEqualTo(1);
        assertThat(job.errorMessage()).contains("未在所给资料中找到");
        assertThat(quizRepository.countQuestions(USER_ID, knowledgeBaseId)).isZero();
        verify(chatModel, times(2)).chat(any(ChatRequest.class), any(LlmConfig.class));
    }

    @Test
    void skipsDuplicateStemWithoutCallingModelAgain() {
        String hash = QuizTextNormalizer.stemHash(STEM);
        quizRepository.insertQuestion(new QuizRepository.NewQuestion(
                USER_ID, knowledgeBaseId, null, chunkId, "进程管理.md",
                RAW_TEXT, "线程是 CPU 调度的基本单位",
                "CHOICE", STEM, hash,
                "[{\"key\":\"A\",\"text\":\"对\"}]", "A", null,
                "这是已有题目的解析内容，用来验证去重逻辑。", "线程", "第2章 进程管理 > 2.3 线程",
                "1", null, "test-model", null, null));
        when(chatModel.chat(any(ChatRequest.class), any(LlmConfig.class)))
                .thenReturn(result(validJson("线程是 CPU 调度的基本单位", STEM)));
        long jobId = quizRepository.insertJob(USER_ID, knowledgeBaseId, 1);

        runner.runSync(jobId, USER_ID, knowledgeBaseId, config(), 1);

        QuizRepository.JobRow job = quizRepository.findJob(jobId).orElseThrow();
        assertThat(job.status()).isEqualTo("FAILED");
        assertThat(job.generatedCount()).isZero();
        assertThat(job.failedCount()).isEqualTo(1);
        assertThat(job.errorMessage()).contains("题干与已有题目重复");
        assertThat(quizRepository.countQuestions(USER_ID, knowledgeBaseId)).isEqualTo(1);
        verify(chatModel, times(1)).chat(any(ChatRequest.class), any(LlmConfig.class));
    }

    @Test
    void skipsNearDuplicateStemWithoutInserting() {
        String hash = QuizTextNormalizer.stemHash(STEM);
        quizRepository.insertQuestion(new QuizRepository.NewQuestion(
                USER_ID, knowledgeBaseId, null, chunkId, "进程管理.md",
                RAW_TEXT, "线程是 CPU 调度的基本单位",
                "CHOICE", STEM, hash,
                "[{\"key\":\"A\",\"text\":\"对\"}]", "A", null,
                "这是已有题目的解析内容，用来验证去重逻辑。", "线程", "第2章 进程管理 > 2.3 线程",
                "1", null, "test-model", null, null));
        String nearStem = "进程与线程在资源分配和调度上的主要区别是什么呢？";
        when(chatModel.chat(any(ChatRequest.class), any(LlmConfig.class)))
                .thenReturn(result(validJson("线程是 CPU 调度的基本单位", nearStem)));
        long jobId = quizRepository.insertJob(USER_ID, knowledgeBaseId, 1);

        runner.runSync(jobId, USER_ID, knowledgeBaseId, config(), 1);

        QuizRepository.JobRow job = quizRepository.findJob(jobId).orElseThrow();
        assertThat(job.status()).isEqualTo("FAILED");
        assertThat(job.generatedCount()).isZero();
        assertThat(job.failedCount()).isEqualTo(1);
        assertThat(job.errorMessage()).contains("过于相似");
        assertThat(quizRepository.countQuestions(USER_ID, knowledgeBaseId)).isEqualTo(1);
        verify(chatModel, times(1)).chat(any(ChatRequest.class), any(LlmConfig.class));
    }

    @Test
    void continuesAfterOneBadTopicAndFinishesPartial() {
        insertChunk(1, RAW_TEXT);
        when(chatModel.chat(any(ChatRequest.class), any(LlmConfig.class)))
                .thenReturn(result("抱歉，我无法出题"),
                        result("抱歉，我无法出题"),
                        result(validJson("线程是 CPU 调度的基本单位", STEM, "B")));
        long jobId = quizRepository.insertJob(USER_ID, knowledgeBaseId, 2);

        runner.runSync(jobId, USER_ID, knowledgeBaseId, config(), 2);

        QuizRepository.JobRow job = quizRepository.findJob(jobId).orElseThrow();
        assertThat(job.status()).isEqualTo("PARTIAL");
        assertThat(job.generatedCount()).isEqualTo(1);
        assertThat(job.failedCount()).isEqualTo(1);
        assertThat(job.errorMessage()).contains("不含 JSON 对象");
        assertThat(quizRepository.countQuestions(USER_ID, knowledgeBaseId)).isEqualTo(1);
        verify(chatModel, times(3)).chat(any(ChatRequest.class), any(LlmConfig.class));
    }

    @Test
    void stopsBatchWhenModelCallFails() {
        insertChunk(1, RAW_TEXT);
        when(chatModel.chat(any(ChatRequest.class), any(LlmConfig.class)))
                .thenThrow(new ChatException("上游 401"));
        long jobId = quizRepository.insertJob(USER_ID, knowledgeBaseId, 2);

        runner.runSync(jobId, USER_ID, knowledgeBaseId, config(), 2);

        QuizRepository.JobRow job = quizRepository.findJob(jobId).orElseThrow();
        assertThat(job.status()).isEqualTo("FAILED");
        assertThat(job.generatedCount()).isZero();
        assertThat(job.failedCount()).isEqualTo(2);
        assertThat(job.errorMessage()).contains("模型调用失败").contains("上游 401");
        verify(chatModel, times(1)).chat(any(ChatRequest.class), any(LlmConfig.class));
    }

    @Test
    void usesKeyExamPointBeforeRandomSampling() {
        long pointId = insertExamPoint("线程", "KEY", "SINGLE_CHOICE,CALCULATION");
        when(chatModel.chat(any(ChatRequest.class), any(LlmConfig.class)))
                .thenReturn(result(validJson("线程是 CPU 调度的基本单位", STEM)));
        long jobId = quizRepository.insertJob(USER_ID, knowledgeBaseId, 1);

        runner.runSync(jobId, USER_ID, knowledgeBaseId, config(), 1);

        assertThat(quizRepository.findJob(jobId).orElseThrow().status()).isEqualTo("SUCCEEDED");
        ArgumentCaptor<ChatRequest> captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chatModel).chat(captor.capture(), any(LlmConfig.class));
        assertThat(captor.getValue().userPrompt())
                .contains("<本题考点>线程（重要度：重点；题型：单选/计算）</本题考点>")
                .contains("优先出需要代入数据计算的小计算题");

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT exam_point_id, importance FROM quiz_question WHERE knowledge_base_id = ?",
                knowledgeBaseId);
        assertThat(((Number) row.get("exam_point_id")).longValue()).isEqualTo(pointId);
        assertThat(row.get("importance")).isEqualTo("KEY");
    }

    @Test
    void doesNotProactivelyUseKnowExamPoint() {
        insertExamPoint("线程", "KNOW", "SINGLE_CHOICE");
        when(chatModel.chat(any(ChatRequest.class), any(LlmConfig.class)))
                .thenReturn(result(validJson("线程是 CPU 调度的基本单位", STEM)));
        long jobId = quizRepository.insertJob(USER_ID, knowledgeBaseId, 1);

        runner.runSync(jobId, USER_ID, knowledgeBaseId, config(), 1);

        ArgumentCaptor<ChatRequest> captor = ArgumentCaptor.forClass(ChatRequest.class);
        verify(chatModel).chat(captor.capture(), any(LlmConfig.class));
        assertThat(captor.getValue().userPrompt()).doesNotContain("<本题考点>");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quiz_question WHERE knowledge_base_id = ? AND exam_point_id IS NOT NULL",
                Integer.class, knowledgeBaseId)).isZero();
    }

    @Test
    void refillsTargetCountBySwitchingTopicAfterDuplicate() {
        insertChunk(1, RAW_TEXT);
        insertChunk(2, RAW_TEXT);
        insertExistingQuestion(STEM);
        when(chatModel.chat(any(ChatRequest.class), any(LlmConfig.class)))
                .thenReturn(result(validJson("线程是 CPU 调度的基本单位", STEM)),
                        result(validJson("线程是 CPU 调度的基本单位", STEM_2, "B")),
                        result(validJson("线程是 CPU 调度的基本单位", STEM_3, "C")));
        long jobId = quizRepository.insertJob(USER_ID, knowledgeBaseId, 2);

        runner.runSync(jobId, USER_ID, knowledgeBaseId, config(), 2);

        QuizRepository.JobRow job = quizRepository.findJob(jobId).orElseThrow();
        assertThat(job.status()).isEqualTo("SUCCEEDED");
        assertThat(job.generatedCount()).isEqualTo(2);
        assertThat(job.failedCount()).isZero();
        assertThat(job.errorMessage()).isNull();
        assertThat(quizRepository.countQuestions(USER_ID, knowledgeBaseId)).isEqualTo(3);
        verify(chatModel, times(3)).chat(any(ChatRequest.class), any(LlmConfig.class));
    }

    @Test
    void duplicateStillFailsWhenNoAlternativeTopicExists() {
        insertExistingQuestion(STEM);
        when(chatModel.chat(any(ChatRequest.class), any(LlmConfig.class)))
                .thenReturn(result(validJson("线程是 CPU 调度的基本单位", STEM)));
        long jobId = quizRepository.insertJob(USER_ID, knowledgeBaseId, 1);

        runner.runSync(jobId, USER_ID, knowledgeBaseId, config(), 1);

        QuizRepository.JobRow job = quizRepository.findJob(jobId).orElseThrow();
        assertThat(job.status()).isEqualTo("FAILED");
        assertThat(job.generatedCount()).isZero();
        assertThat(job.failedCount()).isEqualTo(1);
        assertThat(job.errorMessage()).contains("题干与已有题目重复");
        verify(chatModel, times(1)).chat(any(ChatRequest.class), any(LlmConfig.class));
    }

    private void insertExistingQuestion(String stem) {
        quizRepository.insertQuestion(new QuizRepository.NewQuestion(
                USER_ID, knowledgeBaseId, null, chunkId, "进程管理.md",
                RAW_TEXT, "线程是 CPU 调度的基本单位",
                "CHOICE", stem, QuizTextNormalizer.stemHash(stem),
                "[{\"key\":\"A\",\"text\":\"对\"}]", "A", null,
                "这是已有题目的解析内容，用来验证去重逻辑。", "线程", "第2章 进程管理 > 2.3 线程",
                "1", null, "test-model", null, null));
    }

    private long insertExamPoint(String pointName, String importance, String questionTypes) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO exam_point(
                    user_id, knowledge_base_id, chapter_path, point_name, importance, question_types)
                VALUES (?, ?, ?, ?, ?, ?)
                RETURNING id
                """, Long.class, USER_ID, knowledgeBaseId,
                "第2章 进程管理 > 2.3 线程", pointName, importance, questionTypes);
    }

    private long insertChunk(int chunkIndex, String rawText) {
        Long documentId = jdbcTemplate.queryForObject("""
                INSERT INTO document(knowledge_base_id, file_name, storage_path, status)
                VALUES (?, '进程管理.md', '/tmp/f12-runner-test.md', 'INDEXED')
                RETURNING id
                """, Long.class, knowledgeBaseId);
        return jdbcTemplate.queryForObject("""
                INSERT INTO chunk(document_id, knowledge_base_id, chunk_index, raw_text, embedding)
                VALUES (?, ?, ?, ?, ?::vector)
                RETURNING id
                """, Long.class, documentId, knowledgeBaseId, chunkIndex, rawText, ZERO_VECTOR);
    }

    private static ResolvedLlmConfig config() {
        return new ResolvedLlmConfig(null, "测试档案",
                new LlmConfig("openai-compatible", "http://localhost:9999", "sk-test",
                        "test-model", 0.2, 512),
                BigDecimal.ZERO, BigDecimal.ZERO);
    }

    private static ChatResult result(String content) {
        return new ChatResult(content, "test-model", false, new ChatUsage(10, 20, false));
    }

    private static final String STEM = "进程与线程在资源分配和调度上的主要区别是什么？";
    private static final String STEM_2 = "同一进程内的线程在地址空间共享上有什么特点？";
    private static final String STEM_3 = "线程切换为什么不需要切换页表？";

    private static String validJson(String quote, String stem) {
        return validJson(quote, stem, "A");
    }

    private static String validJson(String quote, String stem, String answer) {
        return """
                {"stem":"%s",
                 "options":[{"key":"A","text":"进程是资源分配的基本单位，线程是 CPU 调度的基本单位"},
                            {"key":"B","text":"线程是资源分配的基本单位，进程是 CPU 调度的基本单位"},
                            {"key":"C","text":"两者都只负责 CPU 调度"},
                            {"key":"D","text":"两者都只负责资源分配"}],
                 "answer":"%s",
                 "explanation":"原文明确写出进程是资源分配的基本单位、线程是 CPU 调度的基本单位。B 把两者说反；C、D 都只强调一个职责，与原文不符。",
                 "sourceQuote":"%s",
                 "tag":"进程与线程",
                 "chapterPath":"第2章 进程管理 > 2.3 线程"}
                """.formatted(stem, answer, quote);
    }
}
