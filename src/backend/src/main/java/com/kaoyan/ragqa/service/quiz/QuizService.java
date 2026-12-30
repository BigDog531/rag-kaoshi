package com.kaoyan.ragqa.service.quiz;

import com.kaoyan.ragqa.entity.enums.GradeSource;
import com.kaoyan.ragqa.entity.enums.QuestionType;
import com.kaoyan.ragqa.entity.enums.QuizSource;
import com.kaoyan.ragqa.repository.QuizRepository;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.service.learning.LearningService;
import com.kaoyan.ragqa.web.dto.CitationResponse;
import com.kaoyan.ragqa.web.dto.QuizAnswerRequest;
import com.kaoyan.ragqa.web.dto.QuizAnswerResponse;
import com.kaoyan.ragqa.web.dto.QuizFacetsResponse;
import com.kaoyan.ragqa.web.dto.QuizHistoryItemResponse;
import com.kaoyan.ragqa.web.dto.QuizHistoryResponse;
import com.kaoyan.ragqa.web.dto.QuizOverviewResponse;
import com.kaoyan.ragqa.web.dto.QuizPracticeItemResponse;
import com.kaoyan.ragqa.web.dto.QuizPracticeResponse;
import com.kaoyan.ragqa.web.dto.QuizTaskProgressResponse;
import com.kaoyan.ragqa.web.dto.QuizWeakPointResponse;
import com.kaoyan.ragqa.web.dto.QuizWrongQuestionPageResponse;
import com.kaoyan.ragqa.web.dto.QuizWrongQuestionResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 学习闭环读路径与作答写路径。
 *
 * 作答写路径在一个事务内完成三件事：写答题流水 → 行锁推进薄弱点掌握度 → 返回新的复习时间。
 * 薄弱点行先 ON CONFLICT DO NOTHING 保证存在，再 FOR UPDATE 锁定，避免并发答题丢更新。
 */
@Service
public class QuizService {

    static final int DEFAULT_PRACTICE_LIMIT = 10;
    static final int MAX_PRACTICE_LIMIT = 20;
    static final int DEFAULT_WRONG_LIMIT = 20;
    static final int MAX_WRONG_LIMIT = 100;
    static final int DEFAULT_HISTORY_SIZE = 20;
    static final int MAX_HISTORY_SIZE = 50;
    /** 单题用时上限 4 小时；超出视为异常值拒绝，避免把统计拉飞。 */
    static final long MAX_ELAPSED_MS = 4L * 60 * 60 * 1000;
    /** 前端只传当前屏幕上的题，「换一组」不需要无上限排除。 */
    static final int MAX_EXCLUDE_IDS = 50;
    static final String MODE_SMART = "smart";
    static final String MODE_WRONG = "wrong";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final KnowledgeBaseAccessService accessService;
    private final QuizRepository quizRepository;
    private final LearningService learningService;

    public QuizService(KnowledgeBaseAccessService accessService, QuizRepository quizRepository,
                       LearningService learningService) {
        this.accessService = accessService;
        this.quizRepository = quizRepository;
        this.learningService = learningService;
    }

    public QuizOverviewResponse overview(Long userId, Long knowledgeBaseId) {
        if (knowledgeBaseId != null) {
            accessService.requireOwnedKb(knowledgeBaseId, userId);
        }
        QuizRepository.OverviewRow row = quizRepository.overview(userId, knowledgeBaseId);
        return new QuizOverviewResponse(
                row.dueCount(), row.unmasteredCount(), row.masteredCount(),
                row.unansweredCount(), row.totalQuestions());
    }

    /** 筛选树：科目 → 章节 → 考点标签，只列当前范围内实际有题目的项。 */
    public QuizFacetsResponse facets(Long userId, Long knowledgeBaseId) {
        if (knowledgeBaseId != null) {
            accessService.requireOwnedKb(knowledgeBaseId, userId);
        }
        Map<String, Map<String, List<QuizRepository.FacetRow>>> tree = new LinkedHashMap<>();
        for (QuizRepository.FacetRow row : quizRepository.listFacets(userId, knowledgeBaseId)) {
            tree.computeIfAbsent(row.subject(), key -> new LinkedHashMap<>())
                    .computeIfAbsent(row.chapter(), key -> new ArrayList<>())
                    .add(row);
        }
        List<String> subjectNames = new ArrayList<>(tree.keySet());
        subjectNames.sort(Comparator
                .comparingInt((String name) -> {
                    int index = QuizSubjectSupport.SUBJECT_ORDER.indexOf(name);
                    return index < 0 ? Integer.MAX_VALUE : index;
                })
                .thenComparing(Comparator.naturalOrder()));
        List<QuizFacetsResponse.SubjectFacet> subjects = new ArrayList<>(subjectNames.size());
        for (String subjectName : subjectNames) {
            Map<String, List<QuizRepository.FacetRow>> chapterMap = tree.get(subjectName);
            List<String> chapterNames = new ArrayList<>(chapterMap.keySet());
            chapterNames.sort(Comparator.naturalOrder());
            List<QuizFacetsResponse.ChapterFacet> chapters = new ArrayList<>(chapterNames.size());
            int subjectCount = 0;
            for (String chapterName : chapterNames) {
                List<QuizRepository.FacetRow> rows = chapterMap.get(chapterName);
                int chapterCount = rows.stream().mapToInt(QuizRepository.FacetRow::questionCount).sum();
                subjectCount += chapterCount;
                List<QuizFacetsResponse.TagFacet> tags = rows.stream()
                        .map(row -> new QuizFacetsResponse.TagFacet(row.tag(), row.questionCount()))
                        .toList();
                chapters.add(new QuizFacetsResponse.ChapterFacet(chapterName, chapterCount, tags));
            }
            subjects.add(new QuizFacetsResponse.SubjectFacet(subjectName, subjectCount, chapters));
        }
        return new QuizFacetsResponse(subjects);
    }

    public QuizPracticeResponse practice(Long userId, Long knowledgeBaseId, Integer limit,
                                         List<Long> excludeQuestionIds) {
        return practice(userId, knowledgeBaseId, limit, excludeQuestionIds, null, null, null, null);
    }

    /**
     * 练习列表：
     * - mode=smart（默认）：到期薄弱点标签优先，每个标签取最新一题；不足再用未作答新题补足；
     * - mode=wrong：只出最近一次答错的题（错题重练），不含答案，作答后按最新结果自动进出错题本；
     * - subject / chapter / tag 三个筛选条件同时作用于到期复习、新题与错题。
     *
     * excludeQuestionIds 用于「换一组」：先排除当前已展示的题，尽量给出新题；
     * 若本库题目不够，再回填被排除的题，保证页面不会突然变空。
     */
    public QuizPracticeResponse practice(Long userId, Long knowledgeBaseId, Integer limit,
                                         List<Long> excludeQuestionIds,
                                         String subject, String chapter, String tag, String mode) {
        if (knowledgeBaseId != null) {
            accessService.requireOwnedKb(knowledgeBaseId, userId);
        }
        int size = limit == null ? DEFAULT_PRACTICE_LIMIT : limit;
        if (size < 1 || size > MAX_PRACTICE_LIMIT) {
            throw badRequest("limit 必须在 1.." + MAX_PRACTICE_LIMIT + " 之间");
        }
        String normalizedMode = mode == null || mode.isBlank()
                ? MODE_SMART : mode.strip().toLowerCase(Locale.ROOT);
        if (!MODE_SMART.equals(normalizedMode) && !MODE_WRONG.equals(normalizedMode)) {
            throw badRequest("mode 只支持 smart 或 wrong");
        }
        QuizFilter filter = buildFilter(subject, chapter, tag);
        List<Long> excluded = sanitizeExcludeIds(excludeQuestionIds);
        int dueCount = quizRepository.countDueWeakPoints(userId, knowledgeBaseId, filter);

        if (MODE_WRONG.equals(normalizedMode)) {
            List<QuizRepository.WrongQuestionRow> rows = quizRepository.listWrongQuestions(
                    userId, knowledgeBaseId, filter, excluded, size, 0);
            if (rows.isEmpty() && !excluded.isEmpty()) {
                rows = quizRepository.listWrongQuestions(
                        userId, knowledgeBaseId, filter, List.of(), size, 0);
            }
            List<QuizPracticeItemResponse> wrongItems = new ArrayList<>(rows.size());
            MasteryLookup masteryLookup = new MasteryLookup(quizRepository, userId, knowledgeBaseId);
            for (QuizRepository.WrongQuestionRow row : rows) {
                QuizRepository.QuestionRow question = row.question();
                wrongItems.add(toPracticeItem(question, false, masteryLookup.masteryOf(question)));
            }
            return new QuizPracticeResponse(dueCount, List.copyOf(wrongItems));
        }

        List<QuizPracticeItemResponse> items = new ArrayList<>(size);
        Set<Long> usedQuestionIds = new HashSet<>();
        MasteryLookup masteryLookup = new MasteryLookup(quizRepository, userId, knowledgeBaseId);

        appendDueQuestions(userId, knowledgeBaseId, size, excluded, filter, items, usedQuestionIds);
        appendUnansweredQuestions(userId, knowledgeBaseId, size, excluded, filter, items,
                usedQuestionIds, masteryLookup);
        // 题目数量不够时用被排除的题回填，避免「换一组」把页面刷空。
        if (items.size() < size && !excluded.isEmpty()) {
            appendDueQuestions(userId, knowledgeBaseId, size, List.of(), filter, items, usedQuestionIds);
            appendUnansweredQuestions(userId, knowledgeBaseId, size, List.of(), filter, items,
                    usedQuestionIds, masteryLookup);
        }
        return new QuizPracticeResponse(dueCount, List.copyOf(items));
    }

    private void appendDueQuestions(Long userId, Long knowledgeBaseId, int size,
                                    List<Long> excluded, QuizFilter filter,
                                    List<QuizPracticeItemResponse> items,
                                    Set<Long> usedQuestionIds) {
        for (QuizRepository.WeakPointRow due
                : quizRepository.listDueWeakPoints(userId, knowledgeBaseId, size, filter)) {
            if (items.size() >= size) {
                return;
            }
            // 归档标签的 knowledge_base_id 为 NULL，按标签自己的库去找题，全库视图下也能取到归档题。
            quizRepository.findLatestQuestionForTagExcluding(
                            userId, due.knowledgeBaseId(), due.tag(), excluded, filter)
                    .filter(question -> usedQuestionIds.add(question.id()))
                    .ifPresent(question -> items.add(
                            toPracticeItem(question, true, due.mastery())));
        }
    }

    private void appendUnansweredQuestions(Long userId, Long knowledgeBaseId, int size,
                                           List<Long> excluded, QuizFilter filter,
                                           List<QuizPracticeItemResponse> items,
                                           Set<Long> usedQuestionIds,
                                           MasteryLookup masteryLookup) {
        if (items.size() >= size) {
            return;
        }
        for (QuizRepository.QuestionRow question
                : quizRepository.listUnansweredQuestionsExcluding(
                        userId, knowledgeBaseId, size * 2, excluded, filter)) {
            if (items.size() >= size) {
                return;
            }
            if (!usedQuestionIds.add(question.id())) {
                continue;
            }
            items.add(toPracticeItem(question, false, masteryLookup.masteryOf(question)));
        }
    }

    /**
     * 本库薄弱点掌握度的一次性查表：练习列表一次可能出十几道题，
     * 逐题查 weak_point 会退化成 N+1；这里第一次用到时才整批拉一次，按 (库, 标签) 命中。
     * 归档标签的 knowledge_base_id 为 NULL，键里用固定占位区分，语义与 findWeakPoint 的
     * IS NOT DISTINCT FROM 一致；同一键出现多行时取第一行，与原先 findFirst 口径相同。
     */
    private static final class MasteryLookup {

        private final QuizRepository repository;
        private final Long userId;
        private final Long knowledgeBaseId;
        private Map<String, Integer> index;

        private MasteryLookup(QuizRepository repository, Long userId, Long knowledgeBaseId) {
            this.repository = repository;
            this.userId = userId;
            this.knowledgeBaseId = knowledgeBaseId;
        }

        private int masteryOf(QuizRepository.QuestionRow question) {
            return index().getOrDefault(
                    key(question.knowledgeBaseId(), question.tag()), 0);
        }

        private Map<String, Integer> index() {
            if (index == null) {
                Map<String, Integer> loaded = new HashMap<>();
                for (QuizRepository.WeakPointRow point
                        : repository.listWeakPoints(userId, knowledgeBaseId)) {
                    loaded.putIfAbsent(key(point.knowledgeBaseId(), point.tag()), point.mastery());
                }
                index = loaded;
            }
            return index;
        }

        private static String key(Long knowledgeBaseId, String tag) {
            return (knowledgeBaseId == null ? "archived" : knowledgeBaseId.toString()) + "|" + tag;
        }
    }

    private static List<Long> sanitizeExcludeIds(List<Long> excludeQuestionIds) {
        if (excludeQuestionIds == null || excludeQuestionIds.isEmpty()) {
            return List.of();
        }
        return excludeQuestionIds.stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .limit(MAX_EXCLUDE_IDS)
                .toList();
    }

    @Transactional
    public QuizAnswerResponse answer(Long userId, Long questionId, QuizAnswerRequest request) {
        QuizRepository.QuestionRow question = quizRepository.findQuestion(questionId, userId)
                .orElseThrow(() -> notFound("题目不存在"));
        if (!QuestionType.CHOICE.name().equals(question.questionType())) {
            throw badRequest("当前只支持单选题作答");
        }
        List<QuizOption> options = parseOptions(question.optionsJson());
        String choice = request == null || request.choice() == null
                ? ""
                : request.choice().strip().toUpperCase(Locale.ROOT);
        if (options.stream().noneMatch(option -> option.key().equals(choice))) {
            throw badRequest("choice 必须是该题选项 A–D 之一");
        }

        boolean correct = choice.equals(question.correctOption());
        Integer durationMs = validateDuration(request == null ? null : request.elapsedMs());
        quizRepository.insertRecord(userId, question.id(), question.knowledgeBaseId(),
                choice, correct, GradeSource.AUTO.name(), QuizSource.PRACTICE.name(), durationMs);
        QuizReviewScheduler.Decision decision = advanceWeakPoint(
                userId, question.knowledgeBaseId(), question.tag(), question.chapterPath(), correct);
        // 学习闭环：本次作答是否推进了该薄弱标签对应的针对性复习任务（没有任务时为 null）。
        QuizTaskProgressResponse taskProgress = learningService.onQuestionAnswered(
                userId, question.knowledgeBaseId(), question.tag(), question.id(), correct,
                decision.mastery());

        boolean sourceDeleted = question.sourceDocumentId() == null || question.sourceChunkId() == null;
        List<CitationResponse> citations = List.of(new CitationResponse(
                1, question.sourceChunkId(), question.sourceDocumentId(),
                question.sourceFileName(), question.sourceQuote(), 0.0));
        return new QuizAnswerResponse(
                correct, question.correctOption(), question.explanation(),
                question.sourceQuote(), question.sourceExcerpt(), question.sourceFileName(),
                sourceDeleted, citations, question.tag(), question.chapterPath(),
                decision.mastery(), decision.nextReviewAt(), decision.mastered(), taskProgress);
    }

    /**
     * 删除单题：资料删除后题目保留为快照，但是否继续练由用户决定；
     * 越权或不存在统一 404；作答流水随外键级联删除。
     */
    @Transactional
    public void deleteQuestion(Long userId, Long questionId) {
        if (!quizRepository.deleteQuestion(questionId, userId)) {
            throw notFound("题目不存在");
        }
    }

    public List<QuizWeakPointResponse> weakPoints(Long userId, Long knowledgeBaseId) {
        if (knowledgeBaseId != null) {
            accessService.requireOwnedKb(knowledgeBaseId, userId);
        }
        return quizRepository.listWeakPoints(userId, knowledgeBaseId).stream()
                .map(point -> new QuizWeakPointResponse(
                        point.id(), point.knowledgeBaseId(), point.knowledgeBaseName(),
                        point.tag(), point.chapterPath(), point.mastery(),
                        point.correctCount(), point.wrongCount(),
                        point.lastAnsweredAt(), point.nextReviewAt()))
                .toList();
    }

    /** 错题本：最近一次作答为错的题，带正确答案与解析供复盘；支持按范围筛选与分页。 */
    public QuizWrongQuestionPageResponse wrongQuestions(Long userId, Long knowledgeBaseId,
                                                        String subject, String chapter, String tag,
                                                        Integer limit, Integer offset) {
        if (knowledgeBaseId != null) {
            accessService.requireOwnedKb(knowledgeBaseId, userId);
        }
        int size = limit == null ? DEFAULT_WRONG_LIMIT : limit;
        if (size < 1 || size > MAX_WRONG_LIMIT) {
            throw badRequest("limit 必须在 1.." + MAX_WRONG_LIMIT + " 之间");
        }
        int start = offset == null ? 0 : offset;
        if (start < 0 || start > 100_000) {
            throw badRequest("offset 必须在 0..100000 之间");
        }
        QuizFilter filter = buildFilter(subject, chapter, tag);
        int total = quizRepository.countWrongQuestions(userId, knowledgeBaseId, filter);
        List<QuizWrongQuestionResponse> items = quizRepository
                .listWrongQuestions(userId, knowledgeBaseId, filter, List.of(), size, start).stream()
                .map(QuizService::toWrongResponse)
                .toList();
        return new QuizWrongQuestionPageResponse(total, items);
    }

    /** 作答历史：每次作答一条流水，带正确率、平均用时与分页，口径与当前筛选一致。 */
    public QuizHistoryResponse history(Long userId, Long knowledgeBaseId,
                                       String subject, String chapter, String tag,
                                       Integer page, Integer size) {
        if (knowledgeBaseId != null) {
            accessService.requireOwnedKb(knowledgeBaseId, userId);
        }
        int currentPage = page == null ? 1 : page;
        if (currentPage < 1) {
            throw badRequest("page 必须从 1 开始");
        }
        int pageSize = size == null ? DEFAULT_HISTORY_SIZE : size;
        if (pageSize < 1 || pageSize > MAX_HISTORY_SIZE) {
            throw badRequest("size 必须在 1.." + MAX_HISTORY_SIZE + " 之间");
        }
        long offsetLong = (long) (currentPage - 1) * pageSize;
        if (offsetLong > 100_000) {
            throw badRequest("分页过深，请缩小范围");
        }
        QuizFilter filter = buildFilter(subject, chapter, tag);
        QuizRepository.HistoryStatsRow stats =
                quizRepository.historyStats(userId, knowledgeBaseId, filter);
        double accuracy = stats.total() == 0
                ? 0.0
                : Math.round((double) stats.correctCount() / stats.total() * 10_000.0) / 10_000.0;
        List<QuizHistoryItemResponse> items = quizRepository
                .listHistory(userId, knowledgeBaseId, filter, pageSize, (int) offsetLong).stream()
                .map(QuizService::toHistoryItem)
                .toList();
        return new QuizHistoryResponse(
                stats.total(), currentPage, pageSize, stats.correctCount(),
                accuracy, Math.round(stats.avgDurationMs()), items);
    }

    private static QuizWrongQuestionResponse toWrongResponse(QuizRepository.WrongQuestionRow row) {
        QuizRepository.QuestionRow question = row.question();
        boolean sourceDeleted = question.sourceDocumentId() == null || question.sourceChunkId() == null;
        return new QuizWrongQuestionResponse(
                question.id(), question.stem(), parseOptions(question.optionsJson()),
                question.knowledgeBaseId(), question.knowledgeBaseName(),
                question.subject(), question.chapter(), question.chapterPath(), question.tag(),
                question.sourceFileName(), sourceDeleted,
                row.lastSelectedOption(), question.correctOption(), question.explanation(),
                question.sourceQuote(), row.lastWrongAt(), row.wrongCount());
    }

    private static QuizHistoryItemResponse toHistoryItem(QuizRepository.HistoryRow row) {
        return new QuizHistoryItemResponse(
                row.recordId(), row.questionId(), row.stem(),
                row.subject(), row.chapter(), row.chapterPath(), row.tag(),
                row.selectedOption(), row.correctOption(), row.correct(),
                row.explanation(), row.sourceQuote(), row.sourceFileName(), row.sourceDeleted(),
                row.durationMs(), row.answeredAt());
    }

    private static QuizFilter buildFilter(String subject, String chapter, String tag) {
        return new QuizFilter(
                cleanFilter(subject, 50, "subject"),
                cleanFilter(chapter, 300, "chapter"),
                cleanFilter(tag, 100, "tag"));
    }

    private static String cleanFilter(String value, int max, String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.length() > max) {
            throw badRequest(name + " 最长 " + max + " 字");
        }
        return trimmed;
    }

    private static Integer validateDuration(Long elapsedMs) {
        if (elapsedMs == null) {
            return null;
        }
        if (elapsedMs < 0 || elapsedMs > MAX_ELAPSED_MS) {
            throw badRequest("elapsedMs 必须在 0.." + MAX_ELAPSED_MS + " 毫秒之间");
        }
        return elapsedMs.intValue();
    }

    private QuizReviewScheduler.Decision advanceWeakPoint(
            Long userId, Long knowledgeBaseId, String tag, String chapterPath, boolean correct) {
        // PostgreSQL timestamptz 只到微秒；这里先截断，保证本次响应与随后读库的值一致。
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        quizRepository.insertWeakPointIfAbsent(new QuizRepository.WeakPointValues(
                userId, knowledgeBaseId, tag, chapterPath, 0, 0, 0, null, null));
        QuizRepository.WeakPointRow current = quizRepository
                .findWeakPointForUpdate(userId, knowledgeBaseId, tag)
                .orElseThrow(() -> new IllegalStateException("薄弱点初始化失败"));

        boolean due = current.nextReviewAt() == null || !current.nextReviewAt().isAfter(now);
        QuizReviewScheduler.Decision decision;
        if (!correct) {
            decision = QuizReviewScheduler.afterWrong(now);
        }
        else if (due) {
            decision = QuizReviewScheduler.afterCorrect(current.mastery(), now);
        }
        else {
            // 未到期重复答对只记流水，不再推进掌握度，避免同一考点连续刷满。
            decision = new QuizReviewScheduler.Decision(
                    current.mastery(), current.nextReviewAt(), current.mastery() >= QuizReviewScheduler.MAX_MASTERY);
        }
        String nextChapterPath = chapterPath == null || chapterPath.isBlank()
                ? current.chapterPath()
                : chapterPath;
        quizRepository.updateWeakPoint(
                current.id(), nextChapterPath, decision.mastery(),
                current.correctCount() + (correct ? 1 : 0),
                current.wrongCount() + (correct ? 0 : 1),
                now, decision.nextReviewAt());
        return decision;
    }

    private static QuizPracticeItemResponse toPracticeItem(
            QuizRepository.QuestionRow question, boolean review, int mastery) {
        return new QuizPracticeItemResponse(
                question.id(), question.stem(), parseOptions(question.optionsJson()),
                question.tag(), question.chapterPath(), question.sourceFileName(),
                question.sourceDocumentId() == null || question.sourceChunkId() == null,
                review, mastery, question.subject(), question.chapter());
    }

    private static List<QuizOption> parseOptions(String optionsJson) {
        try {
            QuizOption[] options = JSON.readValue(optionsJson, QuizOption[].class);
            return Arrays.stream(options)
                    .sorted(Comparator.comparing(QuizOption::key))
                    .toList();
        }
        catch (JacksonException ex) {
            throw new IllegalStateException("题目选项数据损坏", ex);
        }
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
