package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 学习闭环数据层：真实写库验证，不 mock。
 * 重点：快照字段、知识库删除后的保留、去重作用域、薄弱点到期查询、任务生命周期。
 * 唯一 RUNNING 索引由 {@link QuizJobUniquenessIntegrationTest} 单独验证（需要真实提交，不能包在测试事务里）。
 */
@SpringBootTest
@Transactional
class QuizRepositoryIntegrationTest {

    private static final long USER_ID = 1L;
    private static final String ZERO_VECTOR = zeroVector();

    @Autowired
    private QuizRepository repository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long knowledgeBaseId;
    private long documentId;
    private long chunkId;

    @BeforeEach
    void setUp() {
        // 开发库可能残留手工出题的 RUNNING 行；只清理本用户，避免误杀别人的任务
        repository.markRunningFailedForUser(USER_ID, "测试清理");
        knowledgeBaseId = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                USER_ID, "F12-quiz-" + UUID.randomUUID(), "学习闭环测试临时库")).getId();
        documentId = jdbcTemplate.queryForObject("""
                INSERT INTO document(knowledge_base_id, file_name, storage_path, status)
                VALUES (?, '操作系统笔记.md', '/tmp/f12-quiz-test.md', 'INDEXED')
                RETURNING id
                """, Long.class, knowledgeBaseId);
        chunkId = jdbcTemplate.queryForObject("""
                INSERT INTO chunk(document_id, knowledge_base_id, chunk_index, raw_text, embedding)
                VALUES (?, ?, 0, ?, ?::vector)
                RETURNING id
                """, Long.class, documentId, knowledgeBaseId,
                "第1章 操作系统 > 1.2 进程管理\n进程是资源分配的基本单位，线程是 CPU 调度的基本单位。"
                        + "一个进程可以包含多个线程，同一进程内的线程共享地址空间。"
                        + "线程切换的开销小于进程切换，因为线程共享同一地址空间，不需要切换页表。"
                        + "进程拥有独立的虚拟地址空间，线程只拥有栈和寄存器上下文；"
                        + "进程间通信需要借助操作系统提供的机制，线程间通信可直接读写共享变量。",
                ZERO_VECTOR);
    }

    @Test
    void insertQuestionKeepsSourceSnapshot() {
        Long questionId = repository.insertQuestion(question());

        QuizRepository.QuestionRow row = repository.findQuestion(questionId, USER_ID).orElseThrow();
        assertThat(row.stem()).isEqualTo("进程与线程的主要区别是什么？");
        assertThat(row.optionsJson()).contains("\"A\"").contains("资源分配");
        assertThat(row.correctOption()).isEqualTo("A");
        assertThat(row.sourceChunkId()).isEqualTo(chunkId);
        assertThat(row.sourceFileName()).isEqualTo("操作系统笔记.md");
        assertThat(row.sourceQuote()).contains("线程是 CPU 调度的基本单位");
        assertThat(row.knowledgeBaseName()).startsWith("F12-quiz-");
        assertThat(repository.findQuestion(questionId, 2L)).isEmpty();
    }

    @Test
    void stemHashIsScopedToUserAndKnowledgeBase() {
        repository.insertQuestion(question());

        String hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
        repository.insertQuestion(new QuizRepository.NewQuestion(
                USER_ID, knowledgeBaseId, documentId, chunkId, "操作系统笔记.md",
                "进程是资源分配的基本单位。", "进程是资源分配的基本单位",
                "CHOICE", "线程是 CPU 调度的基本单位。", hash,
                "[{\"key\":\"A\",\"text\":\"对\"},{\"key\":\"B\",\"text\":\"错\"},"
                        + "{\"key\":\"C\",\"text\":\"不确定\"},{\"key\":\"D\",\"text\":\"以上都不对\"}]",
                "A", null, "这是解析内容，用来验证字段。", "进程管理", "第1章 操作系统 > 1.2 进程管理",
                "1", null, "test-model", null, null));
        assertThat(repository.existsStemHash(USER_ID, knowledgeBaseId, hash)).isTrue();
        assertThat(repository.existsStemHash(2L, knowledgeBaseId, hash)).isFalse();
    }

    @Test
    void findsIndexedChunks() {
        assertThat(repository.countIndexedChunks(knowledgeBaseId)).isEqualTo(1);

        List<QuizRepository.SourceChunkRow> byKeyword =
                repository.findChunksByKeyword(knowledgeBaseId, "进程管理", 3);
        assertThat(byKeyword).hasSize(1);
        assertThat(byKeyword.get(0).fileName()).isEqualTo("操作系统笔记.md");

        assertThat(repository.findChunksByKeyword(knowledgeBaseId, "不存在的关键词", 3)).isEmpty();
        assertThat(repository.sampleIndexedChunks(knowledgeBaseId, 5)).hasSize(1);
    }

    @Test
    void weakPointDueQueryAndUpdate() {
        repository.insertQuestion(question());
        repository.insertWeakPoint(new QuizRepository.WeakPointValues(
                USER_ID, knowledgeBaseId, "进程管理", "第1章 操作系统 > 1.2 进程管理",
                1, 1, 0, Instant.now(), Instant.now().minusSeconds(60)));

        QuizRepository.WeakPointRow due =
                repository.listDueWeakPoints(USER_ID, knowledgeBaseId, 10).get(0);
        assertThat(due.tag()).isEqualTo("进程管理");
        assertThat(due.mastery()).isEqualTo(1);
        assertThat(due.knowledgeBaseName()).startsWith("F12-quiz-");
        assertThat(repository.countDueWeakPoints(USER_ID, knowledgeBaseId)).isEqualTo(1);
        assertThat(repository.countUnmasteredWeakPoints(USER_ID, knowledgeBaseId)).isEqualTo(1);

        repository.updateWeakPoint(due.id(), due.chapterPath(), 5, 5, 0, Instant.now(), null);

        assertThat(repository.listDueWeakPoints(USER_ID, knowledgeBaseId, 10)).isEmpty();
        assertThat(repository.countDueWeakPoints(USER_ID, knowledgeBaseId)).isZero();
        assertThat(repository.countWeakPointsByMastery(USER_ID, knowledgeBaseId, 5)).isEqualTo(1);
        assertThat(repository.findWeakPoint(USER_ID, knowledgeBaseId, "进程管理"))
                .get().extracting(QuizRepository.WeakPointRow::mastery).isEqualTo(5);
    }

    @Test
    void recordFlowCountsUnanswered() {
        Long questionId = repository.insertQuestion(question());
        assertThat(repository.countUnansweredQuestions(USER_ID, knowledgeBaseId)).isEqualTo(1);
        assertThat(repository.countQuestions(USER_ID, knowledgeBaseId)).isEqualTo(1);

        Long recordId = repository.insertRecord(USER_ID, questionId, knowledgeBaseId,
                "A", true, "AUTO", "PRACTICE");

        assertThat(recordId).isPositive();
        assertThat(repository.countUnansweredQuestions(USER_ID, knowledgeBaseId)).isZero();
        assertThat(repository.findLatestQuestionForTag(USER_ID, knowledgeBaseId, "进程管理"))
                .get().extracting(QuizRepository.QuestionRow::id).isEqualTo(questionId);
    }

    @Test
    void deletingKnowledgeBaseKeepsQuestionAndWeakPoint() {
        Long questionId = repository.insertQuestion(question());
        repository.insertWeakPoint(new QuizRepository.WeakPointValues(
                USER_ID, knowledgeBaseId, "进程管理", "第1章 操作系统 > 1.2 进程管理",
                1, 1, 0, Instant.now(), Instant.now().plusSeconds(3600)));

        jdbcTemplate.update("DELETE FROM knowledge_base WHERE id = ?", knowledgeBaseId);

        QuizRepository.QuestionRow row = repository.findQuestion(questionId, USER_ID).orElseThrow();
        assertThat(row.knowledgeBaseId()).isNull();
        assertThat(row.sourceDocumentId()).isNull();
        assertThat(row.sourceChunkId()).isNull();
        assertThat(row.knowledgeBaseName()).isNull();
        assertThat(row.sourceQuote()).contains("线程是 CPU 调度的基本单位");
        assertThat(row.sourceExcerpt()).contains("进程是资源分配的基本单位");

        assertThat(repository.findWeakPoint(USER_ID, null, "进程管理"))
                .get().extracting(QuizRepository.WeakPointRow::knowledgeBaseId).isNull();
        // countQuestions(user, null) 现在是「全库」语义；这里只核对本题确实被归档保留。
        Integer archived = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM quiz_question
                WHERE user_id = ? AND knowledge_base_id IS NULL AND id = ?
                """, Integer.class, USER_ID, questionId);
        assertThat(archived).isEqualTo(1);
    }

    @Test
    void runningJobIsUniqueAndRecoverable() {
        Long firstJob = repository.insertJob(USER_ID, knowledgeBaseId, 10);
        assertThat(repository.hasRunningJob(USER_ID)).isTrue();
        assertThat(repository.findJobForUser(firstJob, USER_ID)).get()
                .extracting(QuizRepository.JobRow::status).isEqualTo("RUNNING");
        assertThat(repository.findJobForUser(firstJob, 2L)).isEmpty();

        repository.updateJobCounts(firstJob, 3, 1);
        repository.finishJob(firstJob, "PARTIAL", "1 题引用不匹配");
        QuizRepository.JobRow finished = repository.findJob(firstJob).orElseThrow();
        assertThat(finished.generatedCount()).isEqualTo(3);
        assertThat(finished.failedCount()).isEqualTo(1);
        assertThat(finished.status()).isEqualTo("PARTIAL");
        assertThat(finished.errorMessage()).contains("引用不匹配");
        assertThat(finished.finishedAt()).isNotNull();

        Long secondJob = repository.insertJob(USER_ID, knowledgeBaseId, 10);
        assertThat(secondJob).isNotEqualTo(firstJob);
        assertThat(repository.markStaleRunningFailed("服务重启，本次出题中断"))
                .isEqualTo(1);
        assertThat(repository.findJob(secondJob)).get()
                .extracting(QuizRepository.JobRow::status).isEqualTo("FAILED");
    }

    private QuizRepository.NewQuestion question() {
        return new QuizRepository.NewQuestion(
                USER_ID, knowledgeBaseId, documentId, chunkId, "操作系统笔记.md",
                "进程是资源分配的基本单位，线程是 CPU 调度的基本单位。一个进程可以包含多个线程。",
                "线程是 CPU 调度的基本单位",
                "CHOICE", "进程与线程的主要区别是什么？",
                "7d0b8d4cb0b6c2b1a17758a8264f1772f8f4a61c4d3b1c7a6f39bf6f43c1d8e7",
                "[{\"key\":\"A\",\"text\":\"进程是资源分配的基本单位，线程是 CPU 调度的基本单位\"},"
                        + "{\"key\":\"B\",\"text\":\"线程是资源分配的基本单位，进程是 CPU 调度的基本单位\"},"
                        + "{\"key\":\"C\",\"text\":\"两者完全没有区别\"},"
                        + "{\"key\":\"D\",\"text\":\"进程不能包含线程\"}]",
                "A", null, "A 正确：原文明确写了两者的基本单位；B 把两者说反；C、D 与原文矛盾。",
                "进程管理", "第1章 操作系统 > 1.2 进程管理", "1", null, "test-model", null, null);
    }

    private static String zeroVector() {
        return "[" + "0,".repeat(511) + "0]";
    }
}
