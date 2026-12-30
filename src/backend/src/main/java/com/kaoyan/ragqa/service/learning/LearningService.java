package com.kaoyan.ragqa.service.learning;

import com.kaoyan.ragqa.repository.LearningRepository;
import com.kaoyan.ragqa.repository.QuizRepository;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.service.quiz.QuizReviewScheduler;
import com.kaoyan.ragqa.service.quiz.QuizSubjectSupport;
import com.kaoyan.ragqa.web.dto.LearningNextActionResponse;
import com.kaoyan.ragqa.web.dto.LearningOverviewResponse;
import com.kaoyan.ragqa.web.dto.LearningRecordCountsResponse;
import com.kaoyan.ragqa.web.dto.LearningRecordPageResponse;
import com.kaoyan.ragqa.web.dto.LearningRecordResponse;
import com.kaoyan.ragqa.web.dto.LearningWeeklyResponse;
import com.kaoyan.ragqa.web.dto.QuizTaskProgressResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskGenerateRequest;
import com.kaoyan.ragqa.web.dto.ReviewTaskGenerateResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskListResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskResponse;
import com.kaoyan.ragqa.web.dto.WeakChapterResponse;
import com.kaoyan.ragqa.web.dto.WeakTagResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 学习闭环收口：把「知识问答 / 刷题 / 外部资料分析」产生的数据统一起来，形成
 * 统一学习记录 → 薄弱点识别（章节粒度）→ 针对性复习任务 → 完成反馈与下一轮迭代。
 *
 * 关键口径：
 * 1) 统一学习记录是读模型（UNION 三张既有流水表），不新建第二份流水，避免双写不一致；
 * 2) 薄弱章节按「库 + 科目 + 归一化章节」聚合，章节名去掉「408-学科-」「408 学科 · 」前缀，
 *    使刷题题目、薄弱点、考点三处口径能合到一起；
 * 3) weakScore = 60% × 章节答错率 + 40% × 未掌握考点占比，等级 WEAK(≥50)/MEDIUM(≥20)/GOOD；
 * 4) 复习任务针对未掌握薄弱标签生成：有题 → PRACTICE（答 N 道不同题自动完成），
 *    无题 → REVIEW（回看资料/问答后手动完成）；同一标签同时只允许一个进行中任务；
 * 5) 任务完成时写掌握度前后快照与正确率反馈；若掌握度仍 < 5，下一轮生成会再次为该标签出任务。
 */
@Service
public class LearningService {

    static final int DEFAULT_RECORD_LIMIT = 20;
    static final int MAX_RECORD_LIMIT = 50;
    static final int MAX_OFFSET = 100_000;
    static final int DEFAULT_TASK_LIMIT = 50;
    static final int MAX_TASK_LIMIT = 100;
    static final int DEFAULT_GENERATE_COUNT = 3;
    static final int MAX_GENERATE_COUNT = 10;
    static final int DEFAULT_TASK_TARGET = 3;
    static final int MAX_WEAK_TAGS_PER_CHAPTER = 8;
    static final int OVERVIEW_WEAK_CHAPTERS = 3;
    static final int TITLE_BRIEF_LENGTH = 200;
    static final int FEEDBACK_MAX_LENGTH = 500;

    static final String TYPE_QUIZ = "QUIZ";
    static final String TYPE_ANALYSIS = "ANALYSIS";
    static final String TYPE_CHAT = "CHAT";
    static final Set<String> RECORD_TYPES = Set.of(TYPE_QUIZ, TYPE_ANALYSIS, TYPE_CHAT);

    static final String TASK_PRACTICE = "PRACTICE";
    static final String TASK_REVIEW = "REVIEW";
    static final String STATUS_OPEN = "OPEN";
    static final String STATUS_DONE = "DONE";

    static final String LEVEL_WEAK = "WEAK";
    static final String LEVEL_MEDIUM = "MEDIUM";
    static final String LEVEL_GOOD = "GOOD";
    /** 章节「掌握不足」的判定线：weakScore ≥ 20（WEAK + MEDIUM）。 */
    static final int WEAK_CHAPTER_THRESHOLD = 20;

    static final String ACTION_DO_TASK = "DO_TASK";
    static final String ACTION_GENERATE_TASKS = "GENERATE_TASKS";
    static final String ACTION_START_LEARNING = "START_LEARNING";
    static final String ACTION_KEEP_GOING = "KEEP_GOING";

    private final KnowledgeBaseAccessService accessService;
    private final QuizRepository quizRepository;
    private final LearningRepository learningRepository;

    public LearningService(KnowledgeBaseAccessService accessService,
                           QuizRepository quizRepository,
                           LearningRepository learningRepository) {
        this.accessService = accessService;
        this.quizRepository = quizRepository;
        this.learningRepository = learningRepository;
    }

    // ---------- 统一学习记录 ----------

    @Transactional(readOnly = true)
    public LearningRecordPageResponse records(Long userId, Long knowledgeBaseId, String type,
                                              Integer limit, Integer offset) {
        if (knowledgeBaseId != null) {
            accessService.requireOwnedKb(knowledgeBaseId, userId);
        }
        String normalizedType = normalizeRecordType(type);
        int size = limit == null ? DEFAULT_RECORD_LIMIT : limit;
        if (size < 1 || size > MAX_RECORD_LIMIT) {
            throw badRequest("limit 必须在 1.." + MAX_RECORD_LIMIT + " 之间");
        }
        int start = offset == null ? 0 : offset;
        if (start < 0 || start > MAX_OFFSET) {
            throw badRequest("offset 必须在 0.." + MAX_OFFSET + " 之间");
        }
        LearningRepository.RecordCounts counts = learningRepository.countRecords(userId, knowledgeBaseId);
        LearningRecordCountsResponse countResponse = new LearningRecordCountsResponse(
                counts.quiz(), counts.analysis(), counts.chat(), counts.total());
        int total = switch (normalizedType == null ? "" : normalizedType) {
            case TYPE_QUIZ -> counts.quiz();
            case TYPE_ANALYSIS -> counts.analysis();
            case TYPE_CHAT -> counts.chat();
            default -> counts.total();
        };
        List<LearningRecordResponse> items = learningRepository
                .listRecords(userId, knowledgeBaseId, normalizedType, size, start).stream()
                .map(LearningService::toRecordResponse)
                .toList();
        return new LearningRecordPageResponse(total, size, start, countResponse, items);
    }

    private static LearningRecordResponse toRecordResponse(LearningRepository.RecordRow row) {
        return new LearningRecordResponse(
                row.type(), row.refId(), row.knowledgeBaseId(), row.knowledgeBaseName(),
                brief(row.title(), TITLE_BRIEF_LENGTH), row.subject(), row.chapter(), row.tag(),
                row.correct(), row.verdict(), row.occurredAt());
    }

    private static String normalizeRecordType(String type) {
        if (type == null || type.isBlank() || "ALL".equalsIgnoreCase(type.strip())) {
            return null;
        }
        String normalized = type.strip().toUpperCase(Locale.ROOT);
        if (!RECORD_TYPES.contains(normalized)) {
            throw badRequest("type 只支持 QUIZ / ANALYSIS / CHAT");
        }
        return normalized;
    }

    // ---------- 薄弱点识别（章节粒度） ----------

    @Transactional(readOnly = true)
    public List<WeakChapterResponse> weakChapters(Long userId, Long knowledgeBaseId) {
        if (knowledgeBaseId != null) {
            accessService.requireOwnedKb(knowledgeBaseId, userId);
        }
        Instant now = Instant.now();
        Map<ChapterKey, ChapterAcc> chapters = new LinkedHashMap<>();
        Map<String, LearningRepository.TagChapterRow> tagChapterMap = tagChapterMap(userId, knowledgeBaseId);

        for (QuizRepository.WeakPointRow point : quizRepository.listWeakPoints(userId, knowledgeBaseId)) {
            ChapterPlacement placement = placeWeakPoint(point, tagChapterMap);
            ChapterKey key = new ChapterKey(point.knowledgeBaseId(), placement.subject(), placement.chapter());
            ChapterAcc acc = chapters.computeIfAbsent(key,
                    k -> new ChapterAcc(k, point.knowledgeBaseName()));
            if (acc.kbName == null) {
                acc.kbName = point.knowledgeBaseName();
            }
            acc.tagCount++;
            acc.wpCorrect += point.correctCount();
            acc.wpWrong += point.wrongCount();
            if (point.mastery() < QuizReviewScheduler.MAX_MASTERY) {
                acc.unmastered++;
                if (point.nextReviewAt() != null && !point.nextReviewAt().isAfter(now)) {
                    acc.due++;
                }
                acc.weakTags.add(new WeakTagResponse(
                        point.tag(), point.mastery(), point.correctCount(), point.wrongCount(),
                        point.nextReviewAt()));
            }
            else {
                acc.mastered++;
            }
        }

        for (LearningRepository.ChapterAccuracyRow row
                : learningRepository.listChapterAccuracy(userId, knowledgeBaseId)) {
            ChapterKey key = new ChapterKey(
                    row.knowledgeBaseId(), row.subject(), normalizeChapter(row.chapter()));
            ChapterAcc acc = chapters.computeIfAbsent(key, k -> new ChapterAcc(k, row.knowledgeBaseName()));
            if (acc.kbName == null) {
                acc.kbName = row.knowledgeBaseName();
            }
            acc.answered += row.answered();
            acc.correct += row.correct();
        }

        for (LearningRepository.ExamPointChapterRow row
                : learningRepository.listExamPointChapterCounts(userId, knowledgeBaseId)) {
            String subject = QuizSubjectSupport.detectSubject(row.chapterPath(), null);
            String chapter = normalizeChapter(
                    QuizSubjectSupport.detectChapter(row.chapterPath(), null));
            ChapterAcc acc = chapters.get(new ChapterKey(row.knowledgeBaseId(), subject, chapter));
            if (acc != null) {
                acc.keyPointCount += row.keyCount();
            }
        }

        List<WeakChapterResponse> result = new ArrayList<>(chapters.size());
        for (ChapterAcc acc : chapters.values()) {
            result.add(acc.toResponse());
        }
        result.sort(Comparator
                .comparingInt(WeakChapterResponse::weakScore).reversed()
                .thenComparing(Comparator.comparingInt(WeakChapterResponse::wrong).reversed())
                .thenComparing(Comparator.comparingInt(WeakChapterResponse::answered).reversed())
                .thenComparing(WeakChapterResponse::subject)
                .thenComparing(WeakChapterResponse::chapter));
        return result;
    }

    private static ChapterPlacement placeWeakPoint(
            QuizRepository.WeakPointRow point,
            Map<String, LearningRepository.TagChapterRow> tagChapterMap) {
        LearningRepository.TagChapterRow mapped = tagChapterMap.get(
                tagKey(point.knowledgeBaseId(), point.tag()));
        if (mapped != null) {
            return new ChapterPlacement(mapped.subject(), normalizeChapter(mapped.chapter()));
        }
        String subject = QuizSubjectSupport.detectSubject(point.chapterPath(), null);
        String chapter = normalizeChapter(QuizSubjectSupport.detectChapter(point.chapterPath(), null));
        return new ChapterPlacement(subject, chapter);
    }

    private Map<String, LearningRepository.TagChapterRow> tagChapterMap(Long userId, Long knowledgeBaseId) {
        Map<String, LearningRepository.TagChapterRow> map = new HashMap<>();
        for (LearningRepository.TagChapterRow row
                : learningRepository.listTagChapters(userId, knowledgeBaseId)) {
            map.putIfAbsent(tagKey(row.knowledgeBaseId(), row.tag()), row);
        }
        return map;
    }

    /**
     * 章节名归一化：把「408-计算机网络-数据链路层」「408 计算机网络 · 网络层」统一成「数据链路层」「网络层」，
     * 让刷题题目、薄弱点、考点三处能按同一章节聚合；同时去掉尾部括号说明。
     */
    static String normalizeChapter(String rawChapter) {
        if (rawChapter == null) {
            return QuizSubjectSupport.UNCLASSIFIED_CHAPTER;
        }
        String value = rawChapter.strip();
        if (value.isEmpty()) {
            return QuizSubjectSupport.UNCLASSIFIED_CHAPTER;
        }
        value = value.replaceFirst(
                "^408[\\s\\-]+(?:数据结构|计算机组成原理|组成原理|操作系统|计算机网络|计网)[\\s\\-·]*",
                "");
        int bracket = value.indexOf('（');
        if (bracket < 0) {
            bracket = value.indexOf('(');
        }
        if (bracket > 0) {
            value = value.substring(0, bracket);
        }
        value = value.strip();
        return value.isEmpty() ? QuizSubjectSupport.UNCLASSIFIED_CHAPTER : truncate(value, 300);
    }

    // ---------- 针对性复习任务 ----------

    @Transactional(readOnly = true)
    public ReviewTaskListResponse reviewTasks(Long userId, Long knowledgeBaseId, String status,
                                              Integer limit) {
        if (knowledgeBaseId != null) {
            accessService.requireOwnedKb(knowledgeBaseId, userId);
        }
        String normalizedStatus = normalizeTaskStatus(status);
        int size = limit == null ? DEFAULT_TASK_LIMIT : limit;
        if (size < 1 || size > MAX_TASK_LIMIT) {
            throw badRequest("limit 必须在 1.." + MAX_TASK_LIMIT + " 之间");
        }
        int openCount = learningRepository.countTasks(userId, knowledgeBaseId, STATUS_OPEN);
        int doneCount = learningRepository.countTasks(userId, knowledgeBaseId, STATUS_DONE);
        List<ReviewTaskResponse> items = learningRepository
                .listTasks(userId, knowledgeBaseId, normalizedStatus, size).stream()
                .map(LearningService::toTaskResponse)
                .toList();
        return new ReviewTaskListResponse(openCount, doneCount, items);
    }

    private static String normalizeTaskStatus(String status) {
        if (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status.strip())) {
            return null;
        }
        String normalized = status.strip().toUpperCase(Locale.ROOT);
        if (!STATUS_OPEN.equals(normalized) && !STATUS_DONE.equals(normalized)) {
            throw badRequest("status 只支持 OPEN 或 DONE");
        }
        return normalized;
    }

    /**
     * 根据未掌握的薄弱考点生成复习任务。
     * 已在进行中的标签不重复生成（数据库部分唯一索引兜底）；有题 → PRACTICE，无题 → REVIEW。
     */
    @Transactional
    public ReviewTaskGenerateResponse generateTasks(Long userId, ReviewTaskGenerateRequest request) {
        if (request == null || request.knowledgeBaseId() == null) {
            throw badRequest("请选择知识库");
        }
        Long knowledgeBaseId = request.knowledgeBaseId();
        accessService.requireOwnedKb(knowledgeBaseId, userId);
        int count = request.count() == null ? DEFAULT_GENERATE_COUNT : request.count();
        if (count < 1 || count > MAX_GENERATE_COUNT) {
            throw badRequest("一次最多生成 " + MAX_GENERATE_COUNT + " 个复习任务");
        }
        String chapterFilter = request.chapter() == null || request.chapter().isBlank()
                ? null : normalizeChapter(request.chapter());
        if (chapterFilter != null && request.chapter().strip().length() > 300) {
            throw badRequest("chapter 最长 300 字");
        }

        Map<String, LearningRepository.TagChapterRow> tagChapterMap = tagChapterMap(userId, knowledgeBaseId);
        Set<String> openTags = new HashSet<>(learningRepository.listOpenTaskTags(userId, knowledgeBaseId));
        List<QuizRepository.WeakPointRow> weakPoints = quizRepository
                .listWeakPoints(userId, knowledgeBaseId).stream()
                .filter(point -> point.mastery() < QuizReviewScheduler.MAX_MASTERY)
                .toList();
        boolean hasWeakPointsInScope = false;
        List<Candidate> candidates = new ArrayList<>();
        for (QuizRepository.WeakPointRow point : weakPoints) {
            ChapterPlacement placement = placeWeakPoint(point, tagChapterMap);
            if (chapterFilter != null && !chapterFilter.equals(placement.chapter())) {
                continue;
            }
            hasWeakPointsInScope = true;
            if (openTags.contains(point.tag())) {
                continue;
            }
            candidates.add(new Candidate(point, placement));
        }
        candidates.sort(Comparator
                .comparingInt((Candidate c) -> c.point().mastery())
                .thenComparing(Comparator.comparingInt((Candidate c) -> c.point().wrongCount()).reversed())
                .thenComparingInt(c -> c.point().correctCount())
                .thenComparing(c -> c.point().tag()));

        List<ReviewTaskResponse> createdTasks = new ArrayList<>();
        int skipped = 0;
        for (Candidate candidate : candidates) {
            if (createdTasks.size() >= count) {
                break;
            }
            QuizRepository.WeakPointRow point = candidate.point();
            // 只按「当前能练到的题量」定目标：未作答新题 + 到期复习题；否则目标数大于队列长度，任务永远完不成
            int available = quizRepository.countPracticeQuestionsForTag(userId, knowledgeBaseId, point.tag());
            String taskType = available >= 1 ? TASK_PRACTICE : TASK_REVIEW;
            int target = available >= 1 ? Math.min(DEFAULT_TASK_TARGET, available) : 1;
            String title = (TASK_PRACTICE.equals(taskType) ? "巩固「" : "回看「")
                    + point.tag() + "」· " + candidate.placement().chapter();
            String reason = taskReason(point, taskType, target);
            Long taskId = learningRepository.insertTaskIfAbsent(new LearningRepository.NewTask(
                    userId, knowledgeBaseId, taskType, candidate.placement().subject(),
                    candidate.placement().chapter(), point.tag(), point.chapterPath(),
                    truncate(title, 300), truncate(reason, 500), target, point.mastery()))
                    .orElse(null);
            if (taskId == null) {
                skipped++;
                continue;
            }
            openTags.add(point.tag());
            learningRepository.findTaskForUser(taskId, userId)
                    .map(LearningService::toTaskResponse)
                    .ifPresent(createdTasks::add);
        }

        String message;
        if (!createdTasks.isEmpty()) {
            message = "已生成 " + createdTasks.size() + " 个针对性复习任务";
        }
        else if (hasWeakPointsInScope) {
            message = "未掌握的薄弱考点都已有进行中的任务，先完成它们再生成新一轮";
        }
        else {
            message = chapterFilter == null
                    ? "当前没有未掌握的薄弱考点，暂不需要生成任务"
                    : "「" + chapterFilter + "」没有未掌握的薄弱考点，暂不需要生成任务";
        }
        return new ReviewTaskGenerateResponse(createdTasks.size(), skipped, message, createdTasks);
    }

    private static String taskReason(QuizRepository.WeakPointRow point, String taskType, int target) {
        String base = "答错 " + point.wrongCount() + " 次、答对 " + point.correctCount()
                + " 次，当前掌握度 " + point.mastery() + "/" + QuizReviewScheduler.MAX_MASTERY;
        if (TASK_PRACTICE.equals(taskType)) {
            return base + "；完成 " + target + " 道不同题目的相关练习即算完成";
        }
        return base + "；暂无对应题目，回看资料或去问答后手动标记完成";
    }

    /**
     * 作答写路径的回调：推进该薄弱标签对应的进行中练习任务。
     * 同一道题重复作答不重复计数；达到目标题量即完成任务并写入反馈与掌握度前后快照。
     */
    @Transactional
    public QuizTaskProgressResponse onQuestionAnswered(Long userId, Long knowledgeBaseId, String tag,
                                                       Long questionId, boolean correct, int masteryAfter) {
        LearningRepository.TaskRow task = learningRepository
                .findOpenTaskForUpdate(userId, knowledgeBaseId, tag).orElse(null);
        if (task == null || !TASK_PRACTICE.equals(task.taskType())) {
            return null;
        }
        if (task.answeredQuestionIds().contains(questionId)) {
            return null;
        }
        List<Long> answeredIds = new ArrayList<>(task.answeredQuestionIds());
        answeredIds.add(questionId);
        int completed = answeredIds.size();
        int correctCount = task.correctCount() + (correct ? 1 : 0);
        if (completed >= task.targetCount()) {
            int masteryBefore = task.masteryBefore() == null ? 0 : task.masteryBefore();
            String feedback = practiceFeedback(task, completed, correctCount, masteryBefore, masteryAfter);
            learningRepository.finishTask(task.id(), answeredIds, completed, correctCount,
                    masteryAfter, truncate(feedback, FEEDBACK_MAX_LENGTH));
            return new QuizTaskProgressResponse(task.id(), task.title(), completed, task.targetCount(),
                    true, feedback);
        }
        learningRepository.updateTaskProgress(task.id(), answeredIds, completed, correctCount);
        return new QuizTaskProgressResponse(task.id(), task.title(), completed, task.targetCount(),
                false, null);
    }

    private static String practiceFeedback(LearningRepository.TaskRow task, int completed,
                                           int correctCount, int masteryBefore, int masteryAfter) {
        int percent = (int) Math.round(correctCount * 100.0 / Math.max(1, completed));
        String tail;
        if (masteryAfter >= QuizReviewScheduler.MAX_MASTERY) {
            tail = "，已掌握";
        }
        else if (masteryAfter > masteryBefore) {
            tail = "，继续按计划复习";
        }
        else {
            tail = "，仍薄弱，可生成新一轮任务";
        }
        return "完成 " + completed + " 道「" + task.tag() + "」练习，答对 " + correctCount
                + " 道，正确率 " + percent + "%；掌握度 " + masteryBefore + "→" + masteryAfter + tail;
    }

    /** 回看任务（无题可练的薄弱考点）由用户手动标记完成；练习任务必须通过答题完成。 */
    @Transactional
    public ReviewTaskResponse completeReviewTask(Long userId, Long taskId) {
        if (taskId == null) {
            throw notFound("复习任务不存在");
        }
        LearningRepository.TaskRow task = learningRepository
                .findTaskForUserForUpdate(taskId, userId)
                .orElseThrow(() -> notFound("复习任务不存在"));
        if (STATUS_DONE.equals(task.status())) {
            return toTaskResponse(task);
        }
        if (!TASK_REVIEW.equals(task.taskType())) {
            throw badRequest("练习任务需要通过答题自动完成，不能手动标记");
        }
        int masteryBefore = task.masteryBefore() == null ? 0 : task.masteryBefore();
        int masteryAfter = quizRepository.findWeakPoint(userId, task.knowledgeBaseId(), task.tag())
                .map(QuizRepository.WeakPointRow::mastery)
                .orElse(masteryBefore);
        String tail = masteryAfter >= QuizReviewScheduler.MAX_MASTERY
                ? "，已掌握"
                : (masteryAfter > masteryBefore ? "，继续按计划复习" : "，可再生成练习任务巩固");
        String feedback = "已回看「" + task.tag() + "」相关资料；掌握度 "
                + masteryBefore + "→" + masteryAfter + tail;
        learningRepository.finishTask(task.id(), task.answeredQuestionIds(),
                Math.max(1, task.completedCount()), task.correctCount(), masteryAfter,
                truncate(feedback, FEEDBACK_MAX_LENGTH));
        return learningRepository.findTaskForUser(task.id(), userId)
                .map(LearningService::toTaskResponse)
                .orElseThrow(() -> notFound("复习任务不存在"));
    }

    // ---------- 闭环总览 ----------

    @Transactional(readOnly = true)
    public LearningOverviewResponse overview(Long userId, Long knowledgeBaseId) {
        if (knowledgeBaseId != null) {
            accessService.requireOwnedKb(knowledgeBaseId, userId);
        }
        LearningRepository.RecordCounts counts = learningRepository.countRecords(userId, knowledgeBaseId);
        LearningRecordCountsResponse recordCounts = new LearningRecordCountsResponse(
                counts.quiz(), counts.analysis(), counts.chat(), counts.total());
        List<WeakChapterResponse> chapters = weakChapters(userId, knowledgeBaseId);
        int weakChapterCount = (int) chapters.stream()
                .filter(chapter -> chapter.weakScore() >= WEAK_CHAPTER_THRESHOLD)
                .count();
        int weakTagCount = chapters.stream().mapToInt(WeakChapterResponse::unmasteredCount).sum();
        int dueCount = chapters.stream().mapToInt(WeakChapterResponse::dueCount).sum();
        int openTaskCount = learningRepository.countTasks(userId, knowledgeBaseId, STATUS_OPEN);
        int doneTaskCount = learningRepository.countTasks(userId, knowledgeBaseId, STATUS_DONE);
        Instant now = Instant.now();
        Instant weekAgo = now.minus(7, ChronoUnit.DAYS);
        Instant twoWeeksAgo = now.minus(14, ChronoUnit.DAYS);
        int doneThisWeek = learningRepository.countDoneTasksSince(userId, knowledgeBaseId, weekAgo);
        ReviewTaskResponse latestCompleted = learningRepository
                .findLatestDoneTask(userId, knowledgeBaseId)
                .map(LearningService::toTaskResponse)
                .orElse(null);

        LearningRepository.QuizWindowStats current =
                learningRepository.quizStatsBetween(userId, knowledgeBaseId, weekAgo, now.plusSeconds(1));
        LearningRepository.QuizWindowStats previous =
                learningRepository.quizStatsBetween(userId, knowledgeBaseId, twoWeeksAgo, weekAgo);
        LearningRepository.RecentActivity activity =
                learningRepository.recentActivitySince(userId, knowledgeBaseId, weekAgo);
        double accuracy = ratio(current.correct(), current.answers());
        double prevAccuracy = ratio(previous.correct(), previous.answers());
        Double accuracyDelta = previous.answers() == 0
                ? null : round4(accuracy - prevAccuracy);
        LearningWeeklyResponse weekly = new LearningWeeklyResponse(
                current.answers(), current.correct(), accuracy,
                previous.answers(), previous.correct(), prevAccuracy, accuracyDelta,
                activity.chatQuestions(), activity.analysisRecords());

        LearningNextActionResponse nextAction;
        if (openTaskCount > 0) {
            nextAction = new LearningNextActionResponse(ACTION_DO_TASK,
                    "有 " + openTaskCount + " 个进行中的复习任务，先完成它们");
        }
        else if (weakChapterCount > 0) {
            nextAction = new LearningNextActionResponse(ACTION_GENERATE_TASKS,
                    "有 " + weakChapterCount + " 个章节掌握不足，生成针对性复习任务");
        }
        else if (counts.total() == 0) {
            nextAction = new LearningNextActionResponse(ACTION_START_LEARNING,
                    "先做一组题、问一个问题或分析一段外部回答，开始积累学习记录");
        }
        else {
            nextAction = new LearningNextActionResponse(ACTION_KEEP_GOING,
                    "当前没有明显薄弱章节，继续问答或生成新题巩固");
        }

        List<WeakChapterResponse> topChapters = chapters.stream()
                .limit(OVERVIEW_WEAK_CHAPTERS)
                .toList();
        return new LearningOverviewResponse(
                recordCounts, weekly, weakChapterCount, weakTagCount, dueCount, topChapters,
                chapters, openTaskCount, doneTaskCount, doneThisWeek, latestCompleted, nextAction);
    }

    // ---------- 映射与工具 ----------

    private static ReviewTaskResponse toTaskResponse(LearningRepository.TaskRow row) {
        double accuracy = ratio(row.correctCount(), row.completedCount());
        return new ReviewTaskResponse(
                row.id(), row.knowledgeBaseId(), row.knowledgeBaseName(), row.taskType(),
                row.subject(), row.chapter(), row.tag(), row.chapterPath(), row.title(), row.reason(),
                row.targetCount(), row.completedCount(), row.correctCount(), accuracy,
                row.status(), row.masteryBefore(), row.masteryAfter(), row.feedback(),
                row.createdAt(), row.updatedAt(), row.completedAt());
    }

    private static String tagKey(Long knowledgeBaseId, String tag) {
        return (knowledgeBaseId == null ? "archived" : knowledgeBaseId) + "|" + tag;
    }

    private static double ratio(int numerator, int denominator) {
        return denominator <= 0 ? 0.0 : round4((double) numerator / denominator);
    }

    private static double round4(double value) {
        return Math.round(value * 10_000.0) / 10_000.0;
    }

    private static String brief(String value, int max) {
        if (value == null) {
            return "";
        }
        String singleLine = value.replaceAll("\\s+", " ").strip();
        return singleLine.length() <= max ? singleLine : singleLine.substring(0, max) + "…";
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private record ChapterKey(Long knowledgeBaseId, String subject, String chapter) {
    }

    private record ChapterPlacement(String subject, String chapter) {
    }

    private record Candidate(QuizRepository.WeakPointRow point, ChapterPlacement placement) {
    }

    private static final class ChapterAcc {
        private final ChapterKey key;
        private String kbName;
        private int answered;
        private int correct;
        private int tagCount;
        private int unmastered;
        private int due;
        private int mastered;
        private int wpCorrect;
        private int wpWrong;
        private int keyPointCount;
        private final List<WeakTagResponse> weakTags = new ArrayList<>();

        private ChapterAcc(ChapterKey key, String kbName) {
            this.key = key;
            this.kbName = kbName;
        }

        private WeakChapterResponse toResponse() {
            int wrong = Math.max(0, answered - correct);
            double wrongRate;
            if (answered > 0) {
                wrongRate = (double) wrong / answered;
            }
            else if (wpCorrect + wpWrong > 0) {
                wrongRate = (double) wpWrong / (wpCorrect + wpWrong);
            }
            else {
                wrongRate = 0.0;
            }
            double unmasteredRate = tagCount > 0 ? (double) unmastered / tagCount : 0.0;
            int weakScore = (int) Math.round(100.0 * (0.6 * wrongRate + 0.4 * unmasteredRate));
            String level = weakScore >= 50 ? LEVEL_WEAK : (weakScore >= 20 ? LEVEL_MEDIUM : LEVEL_GOOD);
            List<WeakTagResponse> tags = weakTags.stream()
                    .sorted(Comparator
                            .comparingInt(WeakTagResponse::mastery)
                            .thenComparing(Comparator.comparingInt(WeakTagResponse::wrongCount).reversed())
                            .thenComparing(WeakTagResponse::tag))
                    .limit(MAX_WEAK_TAGS_PER_CHAPTER)
                    .toList();
            return new WeakChapterResponse(
                    key.knowledgeBaseId(), kbName, key.subject(), key.chapter(),
                    answered, correct, wrong, ratio(correct, answered),
                    tagCount, unmastered, due, mastered,
                    weakScore, level, keyPointCount, tags);
        }
    }
}
