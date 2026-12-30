package com.kaoyan.ragqa.service.quiz;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.repository.QuizRepository;
import com.kaoyan.ragqa.web.dto.QuizAnswerRequest;
import com.kaoyan.ragqa.web.dto.QuizAnswerResponse;
import com.kaoyan.ragqa.web.dto.QuizFacetsResponse;
import com.kaoyan.ragqa.web.dto.QuizHistoryResponse;
import com.kaoyan.ragqa.web.dto.QuizOverviewResponse;
import com.kaoyan.ragqa.web.dto.QuizPracticeItemResponse;
import com.kaoyan.ragqa.web.dto.QuizPracticeResponse;
import com.kaoyan.ragqa.web.dto.QuizWeakPointResponse;
import com.kaoyan.ragqa.web.dto.QuizWrongQuestionPageResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 学习闭环写路径：真实写库验证「答题流水 + 薄弱点掌握度 + 复习时间」，
 * 以及练习优先级、概览计数和删库后记录保留。
 */
@SpringBootTest
@Transactional
class QuizServiceIntegrationTest {

    private static final long USER_ID = 1L;
    private static final long OTHER_USER_ID = 2L;
    private static final String ZERO_VECTOR = "[" + "0,".repeat(511) + "0]";
    private static final String OPTIONS = """
            [{"key":"A","text":"进程是资源分配的基本单位"},
             {"key":"B","text":"线程是资源分配的基本单位"},
             {"key":"C","text":"两者都只负责 CPU 调度"},
             {"key":"D","text":"两者都只负责资源分配"}]
            """;

    @Autowired
    private QuizService quizService;

    @Autowired
    private QuizRepository quizRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long knowledgeBaseId;
    private long documentId;
    private long chunkId;

    @BeforeEach
    void setUp() {
        knowledgeBaseId = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                USER_ID, "F12-service-" + UUID.randomUUID(), "学习闭环测试临时库")).getId();
        documentId = jdbcTemplate.queryForObject("""
                INSERT INTO document(knowledge_base_id, file_name, storage_path, status)
                VALUES (?, '进程管理.md', '/tmp/f12-service-test.md', 'INDEXED')
                RETURNING id
                """, Long.class, knowledgeBaseId);
        chunkId = jdbcTemplate.queryForObject("""
                INSERT INTO chunk(document_id, knowledge_base_id, chunk_index, raw_text, embedding)
                VALUES (?, ?, 0, ?, ?::vector)
                RETURNING id
                """, Long.class, documentId, knowledgeBaseId,
                "第1章 操作系统 > 1.2 进程管理\n进程是资源分配的基本单位，线程是 CPU 调度的基本单位。",
                ZERO_VECTOR);
    }

    @Test
    void correctAnswerWritesRecordAndAdvancesMastery() {
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");

        QuizAnswerResponse response = quizService.answer(
                USER_ID, questionId, new QuizAnswerRequest("a"));

        assertThat(response.correct()).isTrue();
        assertThat(response.correctOption()).isEqualTo("A");
        assertThat(response.explanation()).contains("进程");
        assertThat(response.sourceQuote()).isEqualTo("进程是资源分配的基本单位");
        assertThat(response.sourceDeleted()).isFalse();
        assertThat(response.citations()).singleElement()
                .satisfies(citation -> {
                    assertThat(citation.chunkId()).isEqualTo(chunkId);
                    assertThat(citation.documentId()).isEqualTo(documentId);
                    assertThat(citation.index()).isEqualTo(1);
                });
        assertThat(response.mastery()).isEqualTo(1);
        assertThat(response.mastered()).isFalse();
        assertThat(response.nextReviewAt())
                .isBetween(Instant.now().plus(1, ChronoUnit.DAYS).minusSeconds(60),
                        Instant.now().plus(1, ChronoUnit.DAYS).plusSeconds(60));

        QuizRepository.WeakPointRow weakPoint =
                quizRepository.findWeakPoint(USER_ID, knowledgeBaseId, "进程管理").orElseThrow();
        assertThat(weakPoint.mastery()).isEqualTo(1);
        assertThat(weakPoint.correctCount()).isEqualTo(1);
        assertThat(weakPoint.wrongCount()).isZero();
        assertThat(quizRepository.countUnansweredQuestions(USER_ID, knowledgeBaseId)).isZero();
        Integer records = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM quiz_record
                WHERE question_id = ? AND user_id = ? AND is_correct = TRUE AND grade_source = 'AUTO'
                """, Integer.class, questionId, USER_ID);
        assertThat(records).isEqualTo(1);
    }

    @Test
    void repeatedCorrectBeforeDueOnlyRecordsWithoutAdvancingMastery() {
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");

        QuizAnswerResponse last = null;
        for (int i = 0; i < 5; i++) {
            last = quizService.answer(USER_ID, questionId, new QuizAnswerRequest("A"));
        }

        assertThat(last).isNotNull();
        assertThat(last.mastery()).isEqualTo(1);
        assertThat(last.mastered()).isFalse();
        assertThat(last.nextReviewAt())
                .isBetween(Instant.now().plus(1, ChronoUnit.DAYS).minusSeconds(60),
                        Instant.now().plus(1, ChronoUnit.DAYS).plusSeconds(60));
        QuizRepository.WeakPointRow weakPoint =
                quizRepository.findWeakPoint(USER_ID, knowledgeBaseId, "进程管理").orElseThrow();
        assertThat(weakPoint.mastery()).isEqualTo(1);
        assertThat(weakPoint.correctCount()).isEqualTo(5);
    }

    @Test
    void correctAnswerAfterDueAdvancesMasteryAndStretchesInterval() {
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");
        quizService.answer(USER_ID, questionId, new QuizAnswerRequest("A"));
        jdbcTemplate.update("""
                UPDATE weak_point SET next_review_at = NOW() - INTERVAL '1 hour'
                WHERE user_id = ? AND knowledge_base_id = ? AND tag = ?
                """, USER_ID, knowledgeBaseId, "进程管理");

        QuizAnswerResponse response = quizService.answer(
                USER_ID, questionId, new QuizAnswerRequest("A"));

        assertThat(response.mastery()).isEqualTo(2);
        assertThat(response.mastered()).isFalse();
        assertThat(response.nextReviewAt())
                .isBetween(Instant.now().plus(3, ChronoUnit.DAYS).minusSeconds(60),
                        Instant.now().plus(3, ChronoUnit.DAYS).plusSeconds(60));
        QuizRepository.WeakPointRow weakPoint =
                quizRepository.findWeakPoint(USER_ID, knowledgeBaseId, "进程管理").orElseThrow();
        assertThat(weakPoint.mastery()).isEqualTo(2);
        assertThat(weakPoint.correctCount()).isEqualTo(2);
    }

    @Test
    void wrongAnswerResetsMasteryToZeroAndSchedulesTomorrow() {
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");
        quizService.answer(USER_ID, questionId, new QuizAnswerRequest("A"));

        QuizAnswerResponse response = quizService.answer(
                USER_ID, questionId, new QuizAnswerRequest("B"));

        assertThat(response.correct()).isFalse();
        assertThat(response.mastery()).isZero();
        assertThat(response.mastered()).isFalse();
        assertThat(response.nextReviewAt())
                .isBetween(Instant.now().plus(1, ChronoUnit.DAYS).minusSeconds(60),
                        Instant.now().plus(1, ChronoUnit.DAYS).plusSeconds(60));
        QuizRepository.WeakPointRow weakPoint =
                quizRepository.findWeakPoint(USER_ID, knowledgeBaseId, "进程管理").orElseThrow();
        assertThat(weakPoint.mastery()).isZero();
        assertThat(weakPoint.correctCount()).isEqualTo(1);
        assertThat(weakPoint.wrongCount()).isEqualTo(1);
    }

    @Test
    void rejectsChoiceThatIsNotAnOptionKey() {
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");

        assertThatThrownBy(() -> quizService.answer(USER_ID, questionId, new QuizAnswerRequest("E")))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThat(quizRepository.countUnansweredQuestions(USER_ID, knowledgeBaseId)).isEqualTo(1);
    }

    @Test
    void hidesOtherUsersQuestionBehindNotFound() {
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");

        assertThatThrownBy(() -> quizService.answer(
                OTHER_USER_ID, questionId, new QuizAnswerRequest("A")))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void rejectsNonChoiceQuestion() {
        long questionId = insertQuestion("进程管理", null, "FILL", "请写出进程与线程的核心区别。");

        assertThatThrownBy(() -> quizService.answer(
                USER_ID, questionId, new QuizAnswerRequest("A")))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getReason()).contains("单选题");
                });
    }

    @Test
    void practicePutsDueTagFirstAndFillsWithUnansweredQuestions() {
        insertWeakPoint("进程管理", 0, Instant.now().minus(1, ChronoUnit.HOURS));
        long dueQuestionId = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");
        long newQuestionId = insertQuestion("内存管理", "A", "CHOICE", "分页和分段在地址转换上的区别是什么？");

        QuizPracticeResponse response = quizService.practice(USER_ID, knowledgeBaseId, 10, null);

        assertThat(response.dueCount()).isEqualTo(1);
        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).questionId()).isEqualTo(dueQuestionId);
        assertThat(response.items().get(0).review()).isTrue();
        assertThat(response.items().get(0).mastery()).isZero();
        assertThat(response.items().get(1).questionId()).isEqualTo(newQuestionId);
        assertThat(response.items().get(1).review()).isFalse();
        assertThat(response.items().get(0).options()).extracting(QuizOption::key)
                .containsExactly("A", "B", "C", "D");
    }

    @Test
    void practiceRotationPutsNewQuestionsBeforeExcludedOnes() {
        List<Long> allIds = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            allIds.add(insertQuestion("轮换标签" + i, "A", "CHOICE",
                    "第 " + i + " 道用于验证换一组的题目，题干内容需要足够长。"));
        }
        List<Long> excluded = allIds.subList(0, 5);
        Set<Long> excludedSet = new HashSet<>(excluded);

        QuizPracticeResponse response = quizService.practice(
                USER_ID, knowledgeBaseId, 10, excluded);

        List<Long> returned = response.items().stream()
                .map(QuizPracticeItemResponse::questionId)
                .toList();
        assertThat(returned).hasSize(10);
        assertThat(returned.subList(0, 5)).noneMatch(excludedSet::contains);
        assertThat(returned.subList(5, 10)).allMatch(excludedSet::contains);
    }

    @Test
    void overviewCountsWeakPointsAndUnansweredQuestions() {
        insertWeakPoint("进程管理", 0, Instant.now().minus(1, ChronoUnit.HOURS));
        insertWeakPoint("内存管理", 5, Instant.now().plus(30, ChronoUnit.DAYS));
        long answered = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");
        insertQuestion("内存管理", "A", "CHOICE", "分页和分段在地址转换上的区别是什么？");
        quizService.answer(USER_ID, answered, new QuizAnswerRequest("A"));

        QuizOverviewResponse overview = quizService.overview(USER_ID, knowledgeBaseId);

        assertThat(overview.dueCount()).isZero();
        assertThat(overview.unmasteredCount()).isEqualTo(1);
        assertThat(overview.masteredCount()).isEqualTo(1);
        assertThat(overview.unansweredCount()).isEqualTo(1);
        assertThat(overview.totalQuestions()).isEqualTo(2);
    }

    @Test
    void keepsLearningRecordsAfterKnowledgeBaseDeletion() {
        insertWeakPoint("进程管理", 0, Instant.now().minus(1, ChronoUnit.HOURS));
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");

        jdbcTemplate.update("DELETE FROM knowledge_base WHERE id = ?", knowledgeBaseId);

        QuizAnswerResponse response = quizService.answer(
                USER_ID, questionId, new QuizAnswerRequest("A"));

        assertThat(response.correct()).isTrue();
        assertThat(response.sourceDeleted()).isTrue();
        assertThat(response.citations()).singleElement()
                .satisfies(citation -> {
                    assertThat(citation.chunkId()).isNull();
                    assertThat(citation.documentId()).isNull();
                    assertThat(citation.fileName()).isEqualTo("进程管理.md");
                });
        assertThat(response.mastery()).isEqualTo(1);

        List<QuizWeakPointResponse> weakPoints = quizService.weakPoints(USER_ID, null).stream()
                .filter(point -> "进程管理".equals(point.tag()))
                .toList();
        assertThat(weakPoints).singleElement().satisfies(point -> {
            assertThat(point.tag()).isEqualTo("进程管理");
            assertThat(point.knowledgeBaseId()).isNull();
            assertThat(point.knowledgeBaseName()).isNull();
            assertThat(point.mastery()).isEqualTo(1);
        });
    }

    @Test
    void allScopeStillShowsArchivedRecordsAfterKnowledgeBaseDeletion() {
        // 共享开发库里可能还有其他到期行，先全部推到未来，只留本题造的到期标签。
        jdbcTemplate.update("""
                UPDATE weak_point SET next_review_at = NOW() + INTERVAL '30 days'
                WHERE user_id = ? AND knowledge_base_id IS NOT NULL
                """, USER_ID);
        String tag = "归档全库" + UUID.randomUUID().toString().substring(0, 8);
        insertWeakPoint(tag, 0, Instant.now().minus(1, ChronoUnit.HOURS));
        long questionId = insertQuestion(tag, "A", "CHOICE", "归档后全库视图仍应看到这道题吗？");

        jdbcTemplate.update("DELETE FROM knowledge_base WHERE id = ?", knowledgeBaseId);

        QuizOverviewResponse overview = quizService.overview(USER_ID, null);
        assertThat(overview.dueCount()).isEqualTo(1);
        assertThat(overview.unmasteredCount()).isGreaterThanOrEqualTo(1);
        assertThat(overview.unansweredCount()).isGreaterThanOrEqualTo(1);
        assertThat(overview.totalQuestions()).isGreaterThanOrEqualTo(1);

        QuizPracticeResponse practice = quizService.practice(USER_ID, null, 10, null);
        assertThat(practice.dueCount()).isEqualTo(1);
        assertThat(practice.items())
                .extracting(QuizPracticeItemResponse::questionId)
                .contains(questionId);
    }

    @Test
    void deletingTwoKnowledgeBasesWithSameTagKeepsBothArchivedWeakPoints() {
        String tag = "归档" + UUID.randomUUID().toString().substring(0, 8);
        insertWeakPoint(tag, 1, Instant.now().plus(1, ChronoUnit.DAYS));
        long secondKbId = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                USER_ID, "F12-service-" + UUID.randomUUID(), "学习闭环测试临时库2")).getId();
        quizRepository.insertWeakPoint(new QuizRepository.WeakPointValues(
                USER_ID, secondKbId, tag, "第1章 操作系统", 1, 1, 0,
                Instant.now(), Instant.now().plus(1, ChronoUnit.DAYS)));
        long archivedQuestionId = insertQuestion(tag, "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");

        // 第二个库归档时不能撞上第一个库已归档的 NULL 行（V16 改为 NULLS DISTINCT）
        jdbcTemplate.update("DELETE FROM knowledge_base WHERE id = ?", knowledgeBaseId);
        jdbcTemplate.update("DELETE FROM knowledge_base WHERE id = ?", secondKbId);

        List<QuizWeakPointResponse> archived = quizService.weakPoints(USER_ID, null).stream()
                .filter(point -> tag.equals(point.tag()))
                .toList();
        assertThat(archived).hasSize(2)
                .allSatisfy(point -> {
                    assertThat(point.knowledgeBaseId()).isNull();
                    assertThat(point.mastery()).isEqualTo(1);
                });

        // 归档题继续作答复用已有归档行，不会每次插入一条重复行
        quizService.answer(USER_ID, archivedQuestionId, new QuizAnswerRequest("A"));
        quizService.answer(USER_ID, archivedQuestionId, new QuizAnswerRequest("A"));
        assertThat(quizService.weakPoints(USER_ID, null).stream()
                .filter(point -> tag.equals(point.tag()))
                .count()).isEqualTo(2);
    }

    @Test
    void deletesOwnQuestionWithAnswerRecordsAndStats() {
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");
        quizService.answer(USER_ID, questionId, new QuizAnswerRequest("A"));
        assertThat(quizRepository.findQuestion(questionId, USER_ID)).isPresent();

        quizService.deleteQuestion(USER_ID, questionId);

        assertThat(quizRepository.findQuestion(questionId, USER_ID)).isEmpty();
        Integer records = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quiz_record WHERE question_id = ?", Integer.class, questionId);
        assertThat(records).isZero();
        assertThat(quizRepository.countUnansweredQuestions(USER_ID, knowledgeBaseId)).isZero();
        assertThat(quizService.overview(USER_ID, knowledgeBaseId).totalQuestions()).isZero();
        assertThatThrownBy(() -> quizService.answer(
                USER_ID, questionId, new QuizAnswerRequest("A")))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void deletesArchivedQuestionAfterKnowledgeBaseDeletion() {
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "归档题目也应该允许删除吗？");
        jdbcTemplate.update("DELETE FROM knowledge_base WHERE id = ?", knowledgeBaseId);
        assertThat(quizRepository.findQuestion(questionId, USER_ID).orElseThrow()
                .knowledgeBaseId()).isNull();

        quizService.deleteQuestion(USER_ID, questionId);

        assertThat(quizRepository.findQuestion(questionId, USER_ID)).isEmpty();
        assertThat(quizService.practice(USER_ID, null, 10, null).items())
                .extracting(QuizPracticeItemResponse::questionId)
                .doesNotContain(questionId);
    }

    @Test
    void deletingLastQuestionAlsoClearsPhantomDueCount() {
        // 共享开发库里 admin 名下可能已有真实到期的 weak_point，先推到未来，只留本题造的到期标签（同 309 行隔离口径）。
        jdbcTemplate.update("""
                UPDATE weak_point SET next_review_at = NOW() + INTERVAL '30 days'
                WHERE user_id = ? AND knowledge_base_id IS NOT NULL
                """, USER_ID);
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "删除唯一题目后不应再有待复习计数。");
        quizService.answer(USER_ID, questionId, new QuizAnswerRequest("B"));
        jdbcTemplate.update("""
                UPDATE weak_point SET next_review_at = NOW() - INTERVAL '1 minute'
                WHERE user_id = ? AND knowledge_base_id = ? AND tag = ?
                """, USER_ID, knowledgeBaseId, "进程管理");
        assertThat(quizService.overview(USER_ID, knowledgeBaseId).dueCount()).isEqualTo(1);
        assertThat(quizService.practice(USER_ID, knowledgeBaseId, 10, null).dueCount()).isEqualTo(1);

        quizService.deleteQuestion(USER_ID, questionId);

        assertThat(quizService.overview(USER_ID, knowledgeBaseId).dueCount()).isZero();
        assertThat(quizService.practice(USER_ID, knowledgeBaseId, 10, null).dueCount()).isZero();
        assertThat(quizService.practice(USER_ID, null, 10, null).dueCount()).isZero();
    }

    @Test
    void hidesOtherUsersQuestionDeletionBehindNotFound() {
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "不能删除别人的题目。");

        assertThatThrownBy(() -> quizService.deleteQuestion(OTHER_USER_ID, questionId))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(quizRepository.findQuestion(questionId, USER_ID)).isPresent();
    }

    @Test
    void derivesSubjectAndChapterAndFiltersPractice() {
        long dataStructure = insertQuestionWithPath(
                "顺序表", "顺序表插入平均移动多少元素？", "408 数据结构 · 线性表（顺序表） > 顺序表",
                "线性表.md", "顺序表插入平均移动多少元素？");
        insertQuestionWithPath(
                "路由算法", "RIP 的距离向量算法如何更新路由表？", "408 计算机网络 · 网络层 > 13. 路由算法",
                "网络层.md", "RIP 的距离向量算法如何更新路由表？");

        QuizFacetsResponse facets = quizService.facets(USER_ID, knowledgeBaseId);
        assertThat(facets.subjects()).extracting(QuizFacetsResponse.SubjectFacet::name)
                .containsExactly("数据结构", "计算机网络");
        assertThat(facets.subjects().get(0).chapters()).extracting(QuizFacetsResponse.ChapterFacet::name)
                .containsExactly("线性表");

        QuizPracticeResponse bySubject = quizService.practice(
                USER_ID, knowledgeBaseId, 10, null, "数据结构", null, null, null);
        assertThat(bySubject.items()).extracting(QuizPracticeItemResponse::questionId)
                .containsExactly(dataStructure);
        assertThat(bySubject.items().get(0).subject()).isEqualTo("数据结构");
        assertThat(bySubject.items().get(0).chapter()).isEqualTo("线性表");

        QuizPracticeResponse byChapterTag = quizService.practice(
                USER_ID, knowledgeBaseId, 10, null, null, "线性表", "顺序表", null);
        assertThat(byChapterTag.items()).extracting(QuizPracticeItemResponse::questionId)
                .containsExactly(dataStructure);

        QuizPracticeResponse otherChapter = quizService.practice(
                USER_ID, knowledgeBaseId, 10, null, null, "网络层", null, null);
        assertThat(otherChapter.items()).hasSize(1);
        assertThat(otherChapter.items().get(0).tag()).isEqualTo("路由算法");
    }

    @Test
    void wrongQuestionsFollowLatestAnswerAndLeaveAfterCorrect() {
        long questionId = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");

        quizService.answer(USER_ID, questionId, new QuizAnswerRequest("B"));
        QuizWrongQuestionPageResponse wrong = quizService.wrongQuestions(
                USER_ID, knowledgeBaseId, null, null, null, 20, 0);
        assertThat(wrong.total()).isEqualTo(1);
        assertThat(wrong.items()).singleElement().satisfies(item -> {
            assertThat(item.questionId()).isEqualTo(questionId);
            assertThat(item.selectedOption()).isEqualTo("B");
            assertThat(item.correctOption()).isEqualTo("A");
            assertThat(item.wrongCount()).isEqualTo(1);
            assertThat(item.explanation()).isNotBlank();
        });

        QuizPracticeResponse wrongPractice = quizService.practice(
                USER_ID, knowledgeBaseId, 10, null, null, null, null, "wrong");
        assertThat(wrongPractice.items()).extracting(QuizPracticeItemResponse::questionId)
                .containsExactly(questionId);

        quizService.answer(USER_ID, questionId, new QuizAnswerRequest("A"));
        assertThat(quizService.wrongQuestions(USER_ID, knowledgeBaseId, null, null, null, 20, 0).total())
                .isZero();
        assertThat(quizService.practice(
                USER_ID, knowledgeBaseId, 10, null, null, null, null, "wrong").items())
                .isEmpty();

        QuizHistoryResponse history = quizService.history(USER_ID, knowledgeBaseId, null, null, null, 1, 20);
        assertThat(history.total()).isEqualTo(2);
        assertThat(history.correctCount()).isEqualTo(1);
        assertThat(history.accuracy()).isEqualTo(0.5);
        assertThat(history.items().get(0).selectedOption()).isEqualTo("A");
        assertThat(history.items().get(1).selectedOption()).isEqualTo("B");
    }

    @Test
    void historyAggregatesAverageDurationAndRejectsInvalidDuration() {
        long first = insertQuestion("进程管理", "A", "CHOICE", "进程和线程在资源分配上的区别是什么？");
        long second = insertQuestion("内存管理", "A", "CHOICE", "分页和分段在地址转换上的区别是什么？");

        quizService.answer(USER_ID, first, new QuizAnswerRequest("A", 3000L));
        quizService.answer(USER_ID, second, new QuizAnswerRequest("B", 1000L));

        QuizHistoryResponse history = quizService.history(USER_ID, knowledgeBaseId, null, null, null, 1, 20);
        assertThat(history.avgDurationMs()).isEqualTo(2000);
        assertThat(history.items()).extracting(item -> item.durationMs())
                .containsExactlyInAnyOrder(3000, 1000);

        assertThatThrownBy(() -> quizService.answer(
                USER_ID, first, new QuizAnswerRequest("A", -1L)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> quizService.answer(
                USER_ID, first, new QuizAnswerRequest("A", 5 * 3600 * 1000L)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void rejectsUnknownPracticeMode() {
        assertThatThrownBy(() -> quizService.practice(
                USER_ID, knowledgeBaseId, 10, null, null, null, null, "smartt"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    private long insertQuestionWithPath(String tag, String stem, String chapterPath,
                                        String fileName, String stemText) {
        return quizRepository.insertQuestion(new QuizRepository.NewQuestion(
                USER_ID, knowledgeBaseId, documentId, chunkId, fileName,
                chapterPath + "\n" + stemText,
                "进程是资源分配的基本单位", "CHOICE", stem, QuizTextNormalizer.stemHash(stemText),
                OPTIONS, "A", null, "解析内容", tag, chapterPath,
                "1", null, "test-model", null, null));
    }

    private long insertQuestion(String tag, String correctOption, String type, String stem) {
        return quizRepository.insertQuestion(new QuizRepository.NewQuestion(
                USER_ID, knowledgeBaseId, documentId, chunkId, "进程管理.md",
                "第1章 操作系统 > 1.2 进程管理\n进程是资源分配的基本单位，线程是 CPU 调度的基本单位。",
                "进程是资源分配的基本单位", type, stem, QuizTextNormalizer.stemHash(stem),
                OPTIONS, correctOption, null,
                "解析内容：进程是资源分配的基本单位，线程是 CPU 调度的基本单位。",
                tag, "第1章 操作系统 > 1.2 进程管理", "1", null, "test-model", null, null));
    }

    private void insertWeakPoint(String tag, int mastery, Instant nextReviewAt) {
        quizRepository.insertWeakPoint(new QuizRepository.WeakPointValues(
                USER_ID, knowledgeBaseId, tag, "第1章 操作系统", mastery,
                0, 0, Instant.now().minus(2, ChronoUnit.DAYS), nextReviewAt));
    }
}
