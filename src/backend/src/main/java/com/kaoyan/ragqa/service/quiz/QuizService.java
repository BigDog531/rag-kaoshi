package com.kaoyan.ragqa.service.quiz;

import com.kaoyan.ragqa.entity.enums.GradeSource;
import com.kaoyan.ragqa.entity.enums.QuestionType;
import com.kaoyan.ragqa.entity.enums.QuizSource;
import com.kaoyan.ragqa.repository.QuizRepository;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.web.dto.CitationResponse;
import com.kaoyan.ragqa.web.dto.QuizAnswerRequest;
import com.kaoyan.ragqa.web.dto.QuizAnswerResponse;
import com.kaoyan.ragqa.web.dto.QuizOverviewResponse;
import com.kaoyan.ragqa.web.dto.QuizPracticeItemResponse;
import com.kaoyan.ragqa.web.dto.QuizPracticeResponse;
import com.kaoyan.ragqa.web.dto.QuizWeakPointResponse;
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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
    /** 前端只传当前屏幕上的题，「换一组」不需要无上限排除。 */
    static final int MAX_EXCLUDE_IDS = 50;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final KnowledgeBaseAccessService accessService;
    private final QuizRepository quizRepository;

    public QuizService(KnowledgeBaseAccessService accessService, QuizRepository quizRepository) {
        this.accessService = accessService;
        this.quizRepository = quizRepository;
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

    /**
     * 练习列表：到期薄弱点标签优先，每个标签取最新一题；不足再用未作答新题补足。
     * dueCount 只数标签，不数题目（计划 D6）。
     *
     * excludeQuestionIds 用于「换一组」：先排除当前已展示的题，尽量给出新题；
     * 若本库题目不够，再回填被排除的题，保证页面不会突然变空。
     */
    public QuizPracticeResponse practice(Long userId, Long knowledgeBaseId, Integer limit,
                                         List<Long> excludeQuestionIds) {
        if (knowledgeBaseId != null) {
            accessService.requireOwnedKb(knowledgeBaseId, userId);
        }
        int size = limit == null ? DEFAULT_PRACTICE_LIMIT : limit;
        if (size < 1 || size > MAX_PRACTICE_LIMIT) {
            throw badRequest("limit 必须在 1.." + MAX_PRACTICE_LIMIT + " 之间");
        }
        List<Long> excluded = sanitizeExcludeIds(excludeQuestionIds);
        int dueCount = quizRepository.countDueWeakPoints(userId, knowledgeBaseId);
        List<QuizPracticeItemResponse> items = new ArrayList<>(size);
        Set<Long> usedQuestionIds = new HashSet<>();

        appendDueQuestions(userId, knowledgeBaseId, size, excluded, items, usedQuestionIds);
        appendUnansweredQuestions(userId, knowledgeBaseId, size, excluded, items, usedQuestionIds);
        // 题目数量不够时用被排除的题回填，避免「换一组」把页面刷空。
        if (items.size() < size && !excluded.isEmpty()) {
            appendDueQuestions(userId, knowledgeBaseId, size, List.of(), items, usedQuestionIds);
            appendUnansweredQuestions(userId, knowledgeBaseId, size, List.of(), items, usedQuestionIds);
        }
        return new QuizPracticeResponse(dueCount, List.copyOf(items));
    }

    private void appendDueQuestions(Long userId, Long knowledgeBaseId, int size,
                                    List<Long> excluded, List<QuizPracticeItemResponse> items,
                                    Set<Long> usedQuestionIds) {
        for (QuizRepository.WeakPointRow due
                : quizRepository.listDueWeakPoints(userId, knowledgeBaseId, size)) {
            if (items.size() >= size) {
                return;
            }
            // 归档标签的 knowledge_base_id 为 NULL，按标签自己的库去找题，全库视图下也能取到归档题。
            quizRepository.findLatestQuestionForTagExcluding(
                            userId, due.knowledgeBaseId(), due.tag(), excluded)
                    .filter(question -> usedQuestionIds.add(question.id()))
                    .ifPresent(question -> items.add(
                            toPracticeItem(question, true, due.mastery())));
        }
    }

    private void appendUnansweredQuestions(Long userId, Long knowledgeBaseId, int size,
                                           List<Long> excluded, List<QuizPracticeItemResponse> items,
                                           Set<Long> usedQuestionIds) {
        if (items.size() >= size) {
            return;
        }
        for (QuizRepository.QuestionRow question
                : quizRepository.listUnansweredQuestionsExcluding(
                        userId, knowledgeBaseId, size * 2, excluded)) {
            if (items.size() >= size) {
                return;
            }
            if (!usedQuestionIds.add(question.id())) {
                continue;
            }
            int mastery = quizRepository.findWeakPoint(userId, question.knowledgeBaseId(), question.tag())
                    .map(QuizRepository.WeakPointRow::mastery)
                    .orElse(0);
            items.add(toPracticeItem(question, false, mastery));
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
        quizRepository.insertRecord(userId, question.id(), question.knowledgeBaseId(),
                choice, correct, GradeSource.AUTO.name(), QuizSource.PRACTICE.name());
        QuizReviewScheduler.Decision decision = advanceWeakPoint(
                userId, question.knowledgeBaseId(), question.tag(), question.chapterPath(), correct);

        boolean sourceDeleted = question.sourceDocumentId() == null || question.sourceChunkId() == null;
        List<CitationResponse> citations = List.of(new CitationResponse(
                1, question.sourceChunkId(), question.sourceDocumentId(),
                question.sourceFileName(), question.sourceQuote(), 0.0));
        return new QuizAnswerResponse(
                correct, question.correctOption(), question.explanation(),
                question.sourceQuote(), question.sourceExcerpt(), question.sourceFileName(),
                sourceDeleted, citations, question.tag(), question.chapterPath(),
                decision.mastery(), decision.nextReviewAt(), decision.mastered());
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
                review, mastery);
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
