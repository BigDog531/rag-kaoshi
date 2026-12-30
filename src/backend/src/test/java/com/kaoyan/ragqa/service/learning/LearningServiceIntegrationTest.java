package com.kaoyan.ragqa.service.learning;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.repository.LearningRepository;
import com.kaoyan.ragqa.repository.QuizRepository;
import com.kaoyan.ragqa.service.quiz.QuizService;
import com.kaoyan.ragqa.web.dto.LearningOverviewResponse;
import com.kaoyan.ragqa.web.dto.LearningRecordPageResponse;
import com.kaoyan.ragqa.web.dto.QuizAnswerRequest;
import com.kaoyan.ragqa.web.dto.QuizAnswerResponse;
import com.kaoyan.ragqa.web.dto.QuizTaskProgressResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskGenerateRequest;
import com.kaoyan.ragqa.web.dto.ReviewTaskGenerateResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskListResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskResponse;
import com.kaoyan.ragqa.web.dto.WeakChapterResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 学习闭环收口写路径与读模型：真实 PostgreSQL，验证
 * 统一学习记录（三类来源合并）→ 章节薄弱点识别 → 针对性复习任务 → 答题推进/完成反馈 → 下一轮迭代。
 */
@SpringBootTest
@Transactional
class LearningServiceIntegrationTest {

    private static final long USER_ID = 1L;
    private static final long OTHER_USER_ID = 2L;
    private static final String ZERO_VECTOR = "[" + "0,".repeat(511) + "0]";
    private static final String OPTIONS = """
            [{"key":"A","text":"选项A"},{"key":"B","text":"选项B"},
             {"key":"C","text":"选项C"},{"key":"D","text":"选项D"}]
            """;

    @Autowired
    private LearningService learningService;

    @Autowired
    private QuizService quizService;

    @Autowired
    private QuizRepository quizRepository;

    @Autowired
    private LearningRepository learningRepository;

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
                USER_ID, "learning-loop-" + UUID.randomUUID(), "学习闭环测试临时库")).getId();
        documentId = jdbcTemplate.queryForObject("""
                INSERT INTO document(knowledge_base_id, file_name, storage_path, status)
                VALUES (?, '408-计算机网络-数据链路层.md', '/tmp/learning-loop-test.md', 'INDEXED')
                RETURNING id
                """, Long.class, knowledgeBaseId);
        chunkId = jdbcTemplate.queryForObject("""
                INSERT INTO chunk(document_id, knowledge_base_id, chunk_index, raw_text, embedding)
                VALUES (?, ?, 0, ?, ?::vector)
                RETURNING id
                """, Long.class, documentId, knowledgeBaseId,
                "408 计算机网络 · 数据链路层 > 3. 差错控制\nCSMA/CD 用于半双工共享式以太网。",
                ZERO_VECTOR);
    }

    // ---------- 统一学习记录 ----------

    @Test
    void recordsUnifyQuizAnalysisAndChatAndRespectTypeFilter() {
        long questionId = insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 适用于哪种以太网？");
        quizService.answer(USER_ID, questionId, new QuizAnswerRequest("A"));
        insertAnalysisRecord("CSMA/CD 用于无线局域网吗？", "HAS_ERROR");
        insertChatSessionWithMessages("CSMA/CD 的退避算法是什么？");

        LearningRecordPageResponse page = learningService.records(USER_ID, knowledgeBaseId, null, 20, 0);

        assertThat(page.total()).isEqualTo(3);
        assertThat(page.counts().quiz()).isEqualTo(1);
        assertThat(page.counts().analysis()).isEqualTo(1);
        assertThat(page.counts().chat()).isEqualTo(1);
        assertThat(page.counts().total()).isEqualTo(3);
        assertThat(page.items()).extracting("type")
                .containsExactlyInAnyOrder("QUIZ", "ANALYSIS", "CHAT");
        assertThat(page.items()).filteredOn(item -> "QUIZ".equals(item.type()))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.correct()).isTrue();
                    assertThat(item.tag()).isEqualTo("CSMA/CD");
                    assertThat(item.title()).contains("CSMA/CD");
                });
        assertThat(page.items()).filteredOn(item -> "CHAT".equals(item.type()))
                .singleElement()
                .satisfies(item -> assertThat(item.title()).isEqualTo("CSMA/CD 的退避算法是什么？"));

        LearningRecordPageResponse onlyQuiz =
                learningService.records(USER_ID, knowledgeBaseId, "quiz", 20, 0);
        assertThat(onlyQuiz.total()).isEqualTo(1);
        assertThat(onlyQuiz.items()).singleElement()
                .satisfies(item -> assertThat(item.type()).isEqualTo("QUIZ"));
        // counts 仍按知识库范围统计三类，不受 type 过滤影响
        assertThat(onlyQuiz.counts().total()).isEqualTo(3);

        LearningRecordPageResponse otherKb =
                learningService.records(USER_ID, knowledgeBaseId, "CHAT", 20, 0);
        assertThat(otherKb.items()).singleElement()
                .satisfies(item -> assertThat(item.type()).isEqualTo("CHAT"));
    }

    @Test
    void recordsValidateTypePagingAndOwnership() {
        assertThatThrownBy(() -> learningService.records(USER_ID, knowledgeBaseId, "VIDEO", 20, 0))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> learningService.records(USER_ID, knowledgeBaseId, null, 0, 0))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> learningService.records(USER_ID, knowledgeBaseId, null, 20, -1))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> learningService.records(OTHER_USER_ID, knowledgeBaseId, null, 20, 0))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    // ---------- 薄弱点识别（章节粒度） ----------

    @Test
    void weakChaptersAggregateByNormalizedChapterAndRankByWeakScore() {
        long q1 = insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题一");
        long q2 = insertQuestion("PPP 协议", "408-计算机网络-数据链路层 > 4. 点对点协议",
                "计算机网络", "408-计算机网络-数据链路层", "A", "PPP 题一");
        long q3 = insertQuestion("ARP 协议", "408 计算机网络 · 网络层 > 9. ARP",
                "计算机网络", "网络层", "A", "ARP 题一");
        quizService.answer(USER_ID, q1, new QuizAnswerRequest("B")); // 错
        quizService.answer(USER_ID, q2, new QuizAnswerRequest("C")); // 错
        quizService.answer(USER_ID, q3, new QuizAnswerRequest("A")); // 对
        jdbcTemplate.update("""
                INSERT INTO exam_point(user_id, knowledge_base_id, chapter_path, point_name, importance)
                VALUES (?, ?, '408 计算机网络 · 数据链路层 > 6. 局域网与广域网', 'CSMA/CD 退避算法', 'KEY')
                """, USER_ID, knowledgeBaseId);

        List<WeakChapterResponse> chapters = learningService.weakChapters(USER_ID, knowledgeBaseId);

        assertThat(chapters).hasSize(2);
        WeakChapterResponse weakest = chapters.get(0);
        assertThat(weakest.chapter()).isEqualTo("数据链路层");
        assertThat(weakest.subject()).isEqualTo("计算机网络");
        assertThat(weakest.answered()).isEqualTo(2);
        assertThat(weakest.correct()).isZero();
        assertThat(weakest.wrong()).isEqualTo(2);
        assertThat(weakest.accuracy()).isZero();
        assertThat(weakest.tagCount()).isEqualTo(2);
        assertThat(weakest.unmasteredCount()).isEqualTo(2);
        assertThat(weakest.weakScore()).isEqualTo(100);
        assertThat(weakest.level()).isEqualTo("WEAK");
        assertThat(weakest.keyPointCount()).isEqualTo(1);
        assertThat(weakest.weakTags()).extracting("tag")
                .containsExactlyInAnyOrder("CSMA/CD", "PPP 协议");

        WeakChapterResponse network = chapters.get(1);
        assertThat(network.chapter()).isEqualTo("网络层");
        assertThat(network.answered()).isEqualTo(1);
        assertThat(network.correct()).isEqualTo(1);
        assertThat(network.accuracy()).isEqualTo(1.0);
        assertThat(network.tagCount()).isEqualTo(1);
        assertThat(network.unmasteredCount()).isEqualTo(1);
        assertThat(network.weakScore()).isEqualTo(40);
        assertThat(network.level()).isEqualTo("MEDIUM");
        assertThat(network.keyPointCount()).isZero();
    }

    @Test
    void weakChaptersRejectOtherUsersKnowledgeBase() {
        assertThatThrownBy(() -> learningService.weakChapters(OTHER_USER_ID, knowledgeBaseId))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    // ---------- 针对性复习任务 ----------

    @Test
    void generateTasksCreatesPracticeAndReviewTasksAndIsIdempotent() {
        long q1 = insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题一");
        insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题二");
        insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题三");
        quizService.answer(USER_ID, q1, new QuizAnswerRequest("B")); // 答错 → 薄弱点
        // 外部分析确认写入的薄弱点（没有对应题目 → 回看任务）
        quizRepository.insertWeakPoint(new QuizRepository.WeakPointValues(
                USER_ID, knowledgeBaseId, "差错控制", "408-计算机网络-数据链路层 > 3. 差错控制",
                0, 0, 2, null, Instant.now()));

        ReviewTaskGenerateResponse first = learningService.generateTasks(
                USER_ID, new ReviewTaskGenerateRequest(knowledgeBaseId, null, null));

        assertThat(first.created()).isEqualTo(2);
        assertThat(first.skipped()).isZero();
        assertThat(first.message()).contains("已生成 2 个");
        ReviewTaskResponse practice = first.tasks().stream()
                .filter(task -> "CSMA/CD".equals(task.tag())).findFirst().orElseThrow();
        assertThat(practice.taskType()).isEqualTo("PRACTICE");
        // 3 道题已答错 1 道（未到期不重复出）→ 当前可练 2 道，目标题量取 2
        assertThat(practice.targetCount()).isEqualTo(2);
        assertThat(practice.chapter()).isEqualTo("数据链路层");
        assertThat(practice.subject()).isEqualTo("计算机网络");
        assertThat(practice.masteryBefore()).isZero();
        assertThat(practice.status()).isEqualTo("OPEN");
        ReviewTaskResponse review = first.tasks().stream()
                .filter(task -> "差错控制".equals(task.tag())).findFirst().orElseThrow();
        assertThat(review.taskType()).isEqualTo("REVIEW");
        assertThat(review.targetCount()).isEqualTo(1);
        assertThat(review.reason()).contains("暂无对应题目");

        // 重复生成：已有进行中任务的标签不重复建
        ReviewTaskGenerateResponse second = learningService.generateTasks(
                USER_ID, new ReviewTaskGenerateRequest(knowledgeBaseId, null, null));
        assertThat(second.created()).isZero();
        assertThat(second.message()).contains("已有进行中的任务");

        // 按章节筛选：该章节没有薄弱点时不出任务
        ReviewTaskGenerateResponse filtered = learningService.generateTasks(
                USER_ID, new ReviewTaskGenerateRequest(knowledgeBaseId, "网络层", null));
        assertThat(filtered.created()).isZero();
        assertThat(filtered.message()).contains("网络层");

        ReviewTaskListResponse list = learningService.reviewTasks(USER_ID, knowledgeBaseId, null, null);
        assertThat(list.openCount()).isEqualTo(2);
        assertThat(list.doneCount()).isZero();
        assertThat(list.items()).hasSize(2);
    }

    @Test
    void generateTasksValidatesRequestAndOwnership() {
        assertThatThrownBy(() -> learningService.generateTasks(USER_ID, null))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> learningService.generateTasks(USER_ID,
                new ReviewTaskGenerateRequest(knowledgeBaseId, null, 0)))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> learningService.generateTasks(USER_ID,
                new ReviewTaskGenerateRequest(knowledgeBaseId, null, 11)))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> learningService.generateTasks(OTHER_USER_ID,
                new ReviewTaskGenerateRequest(knowledgeBaseId, null, 1)))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> learningService.reviewTasks(USER_ID, knowledgeBaseId, "CLOSED", null))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void answeringTargetTagQuestionsAdvancesAndCompletesTaskWithFeedback() {
        long q1 = insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题一");
        long q2 = insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题二");
        long q3 = insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题三");
        long other = insertQuestion("PPP 协议", "408-计算机网络-数据链路层 > 4. 点对点协议",
                "计算机网络", "408-计算机网络-数据链路层", "A", "PPP 题一");
        // 第 4 道同标签题保证「答错 1 道后仍有 3 道可练」，目标题量才够 3 道
        insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题四");
        quizService.answer(USER_ID, q1, new QuizAnswerRequest("B")); // 答错，建立薄弱点
        ReviewTaskGenerateResponse generated = learningService.generateTasks(
                USER_ID, new ReviewTaskGenerateRequest(knowledgeBaseId, null, 1));
        ReviewTaskResponse task = generated.tasks().get(0);
        assertThat(task.tag()).isEqualTo("CSMA/CD");
        assertThat(task.targetCount()).isEqualTo(3);

        // 别的标签作答不推进任务
        QuizAnswerResponse otherAnswer = quizService.answer(USER_ID, other, new QuizAnswerRequest("A"));
        assertThat(otherAnswer.taskProgress()).isNull();

        // 模拟复习到期：答对才能推进掌握度
        jdbcTemplate.update("""
                UPDATE weak_point SET next_review_at = NOW() - INTERVAL '1 hour'
                WHERE user_id = ? AND knowledge_base_id = ? AND tag = 'CSMA/CD'
                """, USER_ID, knowledgeBaseId);

        QuizAnswerResponse first = quizService.answer(USER_ID, q1, new QuizAnswerRequest("A"));
        assertThat(first.taskProgress()).isNotNull();
        assertThat(first.taskProgress().completedCount()).isEqualTo(1);
        assertThat(first.taskProgress().targetCount()).isEqualTo(3);
        assertThat(first.taskProgress().completed()).isFalse();
        assertThat(first.mastery()).isEqualTo(1);

        // 同一道题重复作答不重复计数
        QuizAnswerResponse duplicate = quizService.answer(USER_ID, q1, new QuizAnswerRequest("A"));
        assertThat(duplicate.taskProgress()).isNull();
        assertThat(learningRepository.findOpenTaskForUpdate(USER_ID, knowledgeBaseId, "CSMA/CD")
                .orElseThrow().completedCount()).isEqualTo(1);

        QuizAnswerResponse second = quizService.answer(USER_ID, q2, new QuizAnswerRequest("A"));
        assertThat(second.taskProgress().completedCount()).isEqualTo(2);
        assertThat(second.taskProgress().completed()).isFalse();

        QuizAnswerResponse third = quizService.answer(USER_ID, q3, new QuizAnswerRequest("A"));
        QuizTaskProgressResponse done = third.taskProgress();
        assertThat(done).isNotNull();
        assertThat(done.completed()).isTrue();
        assertThat(done.completedCount()).isEqualTo(3);
        assertThat(done.feedback()).contains("完成 3 道「CSMA/CD」练习")
                .contains("答对 3 道").contains("正确率 100%").contains("掌握度 0→1");

        ReviewTaskListResponse list = learningService.reviewTasks(USER_ID, knowledgeBaseId, "DONE", null);
        assertThat(list.doneCount()).isEqualTo(1);
        assertThat(list.openCount()).isZero();
        ReviewTaskResponse finished = list.items().get(0);
        assertThat(finished.status()).isEqualTo("DONE");
        assertThat(finished.completedAt()).isNotNull();
        assertThat(finished.masteryBefore()).isZero();
        assertThat(finished.masteryAfter()).isEqualTo(1);
        assertThat(finished.feedback()).contains("掌握度 0→1");

        // 持续迭代：掌握度仍 < 5，可再次生成新一轮任务
        ReviewTaskGenerateResponse nextRound = learningService.generateTasks(
                USER_ID, new ReviewTaskGenerateRequest(knowledgeBaseId, null, 1));
        assertThat(nextRound.created()).isEqualTo(1);
        assertThat(nextRound.tasks().get(0).tag()).isEqualTo("CSMA/CD");
        assertThat(nextRound.tasks().get(0).id()).isNotEqualTo(task.id());
    }

    @Test
    void practiceTaskTargetMatchesActuallyPracticeableQuestions() {
        // 3 道题，先答错 1 道：剩余 2 道未作答新题、且薄弱点未到期 → 目标题量应为 2 而不是 3
        long q1 = insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题一");
        long q2 = insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题二");
        long q3 = insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题三");
        quizService.answer(USER_ID, q1, new QuizAnswerRequest("B"));

        ReviewTaskResponse task = learningService.generateTasks(
                USER_ID, new ReviewTaskGenerateRequest(knowledgeBaseId, null, 1)).tasks().get(0);
        assertThat(task.taskType()).isEqualTo("PRACTICE");
        assertThat(task.targetCount()).isEqualTo(2);

        QuizAnswerResponse second = quizService.answer(USER_ID, q2, new QuizAnswerRequest("A"));
        assertThat(second.taskProgress().completedCount()).isEqualTo(1);
        assertThat(second.taskProgress().targetCount()).isEqualTo(2);
        assertThat(second.taskProgress().completed()).isFalse();

        QuizAnswerResponse third = quizService.answer(USER_ID, q3, new QuizAnswerRequest("A"));
        assertThat(third.taskProgress().completed()).isTrue();
        assertThat(third.taskProgress().completedCount()).isEqualTo(2);
        assertThat(third.taskProgress().feedback()).contains("完成 2 道「CSMA/CD」练习")
                .contains("答对 2 道").contains("正确率 100%");
    }

    @Test
    void reviewTaskCompletesManuallyOnlyForReviewType() {
        quizRepository.insertWeakPoint(new QuizRepository.WeakPointValues(
                USER_ID, knowledgeBaseId, "差错控制", "408-计算机网络-数据链路层 > 3. 差错控制",
                0, 0, 2, null, Instant.now()));
        ReviewTaskGenerateResponse generated = learningService.generateTasks(
                USER_ID, new ReviewTaskGenerateRequest(knowledgeBaseId, null, 1));
        ReviewTaskResponse review = generated.tasks().get(0);
        assertThat(review.taskType()).isEqualTo("REVIEW");

        assertThatThrownBy(() -> learningService.completeReviewTask(OTHER_USER_ID, review.id()))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        ReviewTaskResponse completed = learningService.completeReviewTask(USER_ID, review.id());
        assertThat(completed.status()).isEqualTo("DONE");
        assertThat(completed.completedCount()).isEqualTo(1);
        assertThat(completed.completedAt()).isNotNull();
        assertThat(completed.feedback()).contains("已回看「差错控制」").contains("掌握度 0→0");
        // 幂等：重复标记不报错、不改反馈
        ReviewTaskResponse again = learningService.completeReviewTask(USER_ID, review.id());
        assertThat(again.status()).isEqualTo("DONE");
        assertThat(again.feedback()).isEqualTo(completed.feedback());

        // 练习任务必须通过答题完成；先答错一道，剩 1 道新题可练 → 目标 1 道
        long q1 = insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题一");
        insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题二");
        quizService.answer(USER_ID, q1, new QuizAnswerRequest("B"));
        ReviewTaskGenerateResponse practiceGen = learningService.generateTasks(
                USER_ID, new ReviewTaskGenerateRequest(knowledgeBaseId, null, 2));
        ReviewTaskResponse practice = practiceGen.tasks().stream()
                .filter(t -> "CSMA/CD".equals(t.tag()))
                .findFirst()
                .orElseThrow();
        assertThat(practice.taskType()).isEqualTo("PRACTICE");
        assertThatThrownBy(() -> learningService.completeReviewTask(USER_ID, practice.id()))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getReason()).contains("通过答题");
                });
        assertThatThrownBy(() -> learningService.completeReviewTask(USER_ID, 999_999L))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex ->
                        assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    // ---------- 闭环总览 ----------

    @Test
    void overviewWalksTheLoopFromEmptyToTasksToFeedbackAndNextRound() {
        LearningOverviewResponse empty = learningService.overview(USER_ID, knowledgeBaseId);
        assertThat(empty.records().total()).isZero();
        assertThat(empty.weakChapterCount()).isZero();
        assertThat(empty.nextAction().code()).isEqualTo("START_LEARNING");

        // 1) 知识问答产生学习记录（还不构成薄弱点）
        insertChatSessionWithMessages("CSMA/CD 是什么？");
        LearningOverviewResponse afterChat = learningService.overview(USER_ID, knowledgeBaseId);
        assertThat(afterChat.records().chat()).isEqualTo(1);
        assertThat(afterChat.weekly().chatQuestions()).isEqualTo(1);
        assertThat(afterChat.nextAction().code()).isEqualTo("KEEP_GOING");

        // 2) 刷题答错 → 薄弱章节识别
        long q1 = insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题一");
        insertQuestion("CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "计算机网络", "408-计算机网络-数据链路层", "A", "CSMA/CD 题二");
        quizService.answer(USER_ID, q1, new QuizAnswerRequest("B"));
        LearningOverviewResponse afterWrong = learningService.overview(USER_ID, knowledgeBaseId);
        assertThat(afterWrong.weakChapterCount()).isEqualTo(1);
        assertThat(afterWrong.weakChapters().get(0).chapter()).isEqualTo("数据链路层");
        assertThat(afterWrong.weakChapters().get(0).level()).isEqualTo("WEAK");
        // 总览一次带回完整薄弱章节列表，口径与 /weak-chapters 完全一致（页面不再重复请求一次）
        assertThat(afterWrong.allWeakChapters()).hasSize(1);
        assertThat(afterWrong.allWeakChapters()).isEqualTo(
                learningService.weakChapters(USER_ID, knowledgeBaseId));
        assertThat(afterWrong.weakTagCount()).isEqualTo(1);
        assertThat(afterWrong.nextAction().code()).isEqualTo("GENERATE_TASKS");
        assertThat(afterWrong.weekly().quizAnswers()).isEqualTo(1);
        assertThat(afterWrong.weekly().quizCorrect()).isZero();
        assertThat(afterWrong.weekly().accuracyDelta()).isNull();

        // 3) 生成针对性复习任务 → 下一步变成完成任务
        ReviewTaskGenerateResponse generated = learningService.generateTasks(
                USER_ID, new ReviewTaskGenerateRequest(knowledgeBaseId, null, 1));
        assertThat(generated.created()).isEqualTo(1);
        LearningOverviewResponse withTask = learningService.overview(USER_ID, knowledgeBaseId);
        assertThat(withTask.openTaskCount()).isEqualTo(1);
        assertThat(withTask.nextAction().code()).isEqualTo("DO_TASK");

        // 4) 完成练习任务（2 道题目标 → 答对 2 题）→ 反馈落库
        jdbcTemplate.update("""
                UPDATE weak_point SET next_review_at = NOW() - INTERVAL '1 hour'
                WHERE user_id = ? AND knowledge_base_id = ? AND tag = 'CSMA/CD'
                """, USER_ID, knowledgeBaseId);
        long q2 = jdbcTemplate.queryForObject("""
                SELECT id FROM quiz_question WHERE user_id = ? AND knowledge_base_id = ? AND tag = 'CSMA/CD'
                ORDER BY id DESC LIMIT 1
                """, Long.class, USER_ID, knowledgeBaseId);
        quizService.answer(USER_ID, q1, new QuizAnswerRequest("A"));
        quizService.answer(USER_ID, q2, new QuizAnswerRequest("A"));

        LearningOverviewResponse afterDone = learningService.overview(USER_ID, knowledgeBaseId);
        assertThat(afterDone.openTaskCount()).isZero();
        assertThat(afterDone.doneTaskCount()).isEqualTo(1);
        assertThat(afterDone.doneThisWeek()).isEqualTo(1);
        assertThat(afterDone.latestCompletedTask()).isNotNull();
        assertThat(afterDone.latestCompletedTask().feedback()).contains("正确率 100%");
        assertThat(afterDone.weekly().quizAnswers()).isEqualTo(3);
        assertThat(afterDone.weekly().quizCorrect()).isEqualTo(2);
        // 掌握度仍 < 5 且章节仍掌握不足 → 下一轮继续生成任务（闭环迭代）
        assertThat(afterDone.weakChapterCount()).isEqualTo(1);
        assertThat(afterDone.nextAction().code()).isEqualTo("GENERATE_TASKS");
        ReviewTaskGenerateResponse roundTwo = learningService.generateTasks(
                USER_ID, new ReviewTaskGenerateRequest(knowledgeBaseId, null, 1));
        assertThat(roundTwo.created()).isEqualTo(1);
    }

    // ---------- helpers ----------

    private long insertQuestion(String tag, String chapterPath, String subject, String chapter,
                                String correctOption, String stem) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO quiz_question(user_id, knowledge_base_id, source_document_id, source_chunk_id,
                    source_file_name, source_excerpt, source_quote, question_type, stem, stem_hash,
                    options, correct_option, explanation, tag, chapter_path, prompt_version,
                    subject, chapter)
                VALUES (?, ?, ?, ?, '408-计算机网络-数据链路层.md', '原文快照', '原文引用', 'CHOICE',
                        ?, ?, ?::jsonb, ?, '解析', ?, ?, 'test', ?, ?)
                RETURNING id
                """, Long.class, USER_ID, knowledgeBaseId, documentId, chunkId,
                stem, hash64(), OPTIONS, correctOption, tag, chapterPath, subject, chapter);
    }

    private void insertAnalysisRecord(String question, String verdict) {
        jdbcTemplate.update("""
                INSERT INTO analysis_record(user_id, knowledge_base_id, question_text, external_answer,
                    verdict, summary, items, citations, prompt_version, status)
                VALUES (?, ?, ?, '外部回答内容至少十个字以上', ?, '分析摘要', '[]'::jsonb, '[]'::jsonb,
                        'test', 'PREVIEW')
                """, USER_ID, knowledgeBaseId, question, verdict);
    }

    private void insertChatSessionWithMessages(String userQuestion) {
        Long sessionId = jdbcTemplate.queryForObject("""
                INSERT INTO chat_session(user_id, knowledge_base_id, title)
                VALUES (?, ?, ?) RETURNING id
                """, Long.class, USER_ID, knowledgeBaseId, userQuestion);
        jdbcTemplate.update("""
                INSERT INTO chat_message(session_id, role, content, cited_chunks, error)
                VALUES (?, 'USER', ?, '[]'::jsonb, FALSE)
                """, sessionId, userQuestion);
        jdbcTemplate.update("""
                INSERT INTO chat_message(session_id, role, content, cited_chunks, error)
                VALUES (?, 'ASSISTANT', '这是回答', '[]'::jsonb, FALSE)
                """, sessionId);
        jdbcTemplate.update("""
                INSERT INTO chat_message(session_id, role, content, cited_chunks, error)
                VALUES (?, 'ASSISTANT', '模型调用失败', '[]'::jsonb, TRUE)
                """, sessionId);
    }

    private static String hash64() {
        String hex = UUID.randomUUID().toString().replace("-", "");
        return (hex + hex).substring(0, 64);
    }
}
