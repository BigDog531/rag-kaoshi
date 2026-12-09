package com.kaoyan.ragqa.service.quiz;

import com.kaoyan.ragqa.config.AsyncConfig;
import com.kaoyan.ragqa.entity.enums.ExamPointImportance;
import com.kaoyan.ragqa.entity.enums.QuestionType;
import com.kaoyan.ragqa.repository.ExamPointRepository;
import com.kaoyan.ragqa.repository.QuizRepository;
import com.kaoyan.ragqa.service.exampoint.ExamPointService;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.LlmCallContext;
import com.kaoyan.ragqa.service.llm.LlmCallType;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.service.retrieval.VectorSearchService;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 异步出题执行器：按主题逐题调用模型、校验原文引用、去重后入库。
 *
 * 失败边界（与计划 D8 一致）：
 * - JSON/校验失败：把原因回喂模型修复 1 次，仍失败则记失败并继续下一题；
 * - 模型调用异常（鉴权、余额、超时）：记失败并停止整批，避免继续烧钱；
 * - 单题失败不会让整批沉没，任务状态按成功数落为 SUCCEEDED / PARTIAL / FAILED。
 */
@Component
public class QuizGenerationRunner {

    private static final Logger log = LoggerFactory.getLogger(QuizGenerationRunner.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_ERROR_MESSAGE = 1000;
    private static final int MAX_FAILURE_BRIEF = 120;
    private static final List<String> ANSWER_KEYS = List.of("A", "B", "C", "D");
    private static final int RECENT_STEM_LIMIT = 200;

    private final QuizRepository quizRepository;
    private final VectorSearchService vectorSearchService;
    private final QuizQuestionParser questionParser;
    private final LlmGateway llmGateway;
    private final ExamPointService examPointService;

    public QuizGenerationRunner(QuizRepository quizRepository,
                                VectorSearchService vectorSearchService,
                                QuizQuestionParser questionParser,
                                LlmGateway llmGateway,
                                ExamPointService examPointService) {
        this.quizRepository = quizRepository;
        this.vectorSearchService = vectorSearchService;
        this.questionParser = questionParser;
        this.llmGateway = llmGateway;
        this.examPointService = examPointService;
    }

    @Async(AsyncConfig.QUIZ_EXECUTOR)
    public void run(Long jobId, Long userId, Long knowledgeBaseId,
                    ResolvedLlmConfig config, int count) {
        runSync(jobId, userId, knowledgeBaseId, config, count);
    }

    /** 同步入口：测试直接调用，避免 @Async 与事务回滚互相干扰。 */
    public void runSync(Long jobId, Long userId, Long knowledgeBaseId,
                        ResolvedLlmConfig config, int count) {
        int generated = 0;
        int failed = 0;
        List<String> failures = new ArrayList<>();
        try {
            List<String> knownTags = quizRepository.listKnownTags(
                    userId, knowledgeBaseId, QuizPromptBuilder.MAX_KNOWN_TAGS);
            List<String> recentStems = new ArrayList<>(quizRepository.listRecentStems(
                    userId, knowledgeBaseId, RECENT_STEM_LIMIT));
            LlmCallContext context = new LlmCallContext(
                    userId, knowledgeBaseId, null, LlmCallType.QUIZ_GENERATE);

            for (Topic topic : buildTopics(userId, knowledgeBaseId, count)) {
                if (generated >= count) {
                    break;
                }
                // 正确答案位置按尝试序号轮换，避免历史数据集中在 B。
                String targetOption = ANSWER_KEYS.get((generated + failed) % ANSWER_KEYS.size());
                String userPrompt = QuizPromptBuilder.userPrompt(
                        topic.chunks(), knownTags, topic.chapterPath(), targetOption,
                        toBrief(topic.examPoint()));
                QuizQuestionParser.ParsedQuestion parsed;
                try {
                    parsed = generateWithOneRepair(context, config, topic, userPrompt, targetOption);
                }
                catch (QuizQuestionParseException ex) {
                    failed++;
                    failures.add(brief(ex.getMessage()));
                    quizRepository.updateJobCounts(jobId, generated, failed);
                    continue;
                }
                catch (RuntimeException ex) {
                    failed++;
                    failures.add("模型调用失败：" + brief(ex.getMessage()));
                    log.warn("出题调用模型失败，停止本批: jobId={}, reason={}", jobId, ex.getMessage());
                    quizRepository.updateJobCounts(jobId, generated, failed);
                    break;
                }

                if (quizRepository.existsStemHash(userId, knowledgeBaseId, parsed.stemHash())) {
                    failed++;
                    failures.add("题干与已有题目重复：" + brief(parsed.draft().stem()));
                    quizRepository.updateJobCounts(jobId, generated, failed);
                    continue;
                }
                if (findNearDuplicate(parsed.draft().stem(), recentStems) != null) {
                    failed++;
                    failures.add("题干与已有题目过于相似：" + brief(parsed.draft().stem()));
                    quizRepository.updateJobCounts(jobId, generated, failed);
                    continue;
                }
                try {
                    quizRepository.insertQuestion(toNewQuestion(
                            userId, knowledgeBaseId, parsed, config, topic.examPoint()));
                    generated++;
                    recentStems.add(parsed.draft().stem());
                }
                catch (RuntimeException ex) {
                    failed++;
                    failures.add("题目入库失败：" + brief(ex.getMessage()));
                    log.warn("出题入库失败: jobId={}, reason={}", jobId, ex.getMessage());
                }
                quizRepository.updateJobCounts(jobId, generated, failed);
            }

            String status = generated >= count ? "SUCCEEDED" : (generated > 0 ? "PARTIAL" : "FAILED");
            String errorMessage = failures.isEmpty()
                    ? null
                    : truncate(String.join("；", failures), MAX_ERROR_MESSAGE);
            quizRepository.finishJob(jobId, status, errorMessage);
        }
        catch (RuntimeException ex) {
            log.error("出题任务异常终止: jobId={}", jobId, ex);
            quizRepository.finishJob(jobId, "FAILED",
                    truncate("出题任务异常终止：" + safeMessage(ex), MAX_ERROR_MESSAGE));
        }
    }

    private QuizQuestionParser.ParsedQuestion generateWithOneRepair(
            LlmCallContext context, ResolvedLlmConfig config, Topic topic,
            String userPrompt, String targetOption) {
        String systemPrompt = QuizPromptBuilder.systemPrompt();
        ChatResult first = llmGateway.chat(
                context, new ChatRequest(systemPrompt, userPrompt, null), config);
        try {
            return questionParser.parse(
                    first.content(), topic.chunks(), topic.primaryFileName(), targetOption);
        }
        catch (QuizQuestionParseException firstFailure) {
            String repairPrompt = QuizPromptBuilder.repairPrompt(userPrompt, firstFailure.getMessage());
            ChatResult repaired = llmGateway.chat(
                    context, new ChatRequest(systemPrompt, repairPrompt, null), config);
            return questionParser.parse(
                    repaired.content(), topic.chunks(), topic.primaryFileName(), targetOption);
        }
    }

    private static String findNearDuplicate(String stem, List<String> recentStems) {
        for (String existing : recentStems) {
            if (QuizStemSimilarity.isNearDuplicate(stem, existing)) {
                return existing;
            }
        }
        return null;
    }

    /**
     * 主题队列：到期/未掌握薄弱标签优先，其次重点与掌握级考点，最后随机抽样已入库片段补新章节。
     * 「了解」级考点不主动出题（D45）；考点检索不到原文时静默跳过，不把整批任务拖成失败。
     */
    private List<Topic> buildTopics(Long userId, Long knowledgeBaseId, int count) {
        List<Topic> topics = new ArrayList<>();
        Set<Long> usedChunkIds = new HashSet<>();

        List<QuizRepository.WeakPointRow> weakPoints = quizRepository
                .listWeakPoints(userId, knowledgeBaseId).stream()
                .filter(point -> point.mastery() < 5)
                .limit(count)
                .toList();
        for (QuizRepository.WeakPointRow point : weakPoints) {
            List<QuizRepository.SourceChunkRow> chunks = new ArrayList<>();
            try {
                vectorSearchService.searchCore(knowledgeBaseId, point.tag(), 3).stream()
                        .map(hit -> toSourceChunk(knowledgeBaseId, hit))
                        .filter(chunk -> usedChunkIds.add(chunk.chunkId()))
                        .forEach(chunks::add);
            }
            catch (RuntimeException ex) {
                log.warn("按薄弱标签检索失败，退回关键词: tag={}, reason={}", point.tag(), ex.getMessage());
            }
            if (chunks.isEmpty()) {
                quizRepository.findChunksByKeyword(knowledgeBaseId, point.tag(), 3).stream()
                        .filter(chunk -> usedChunkIds.add(chunk.chunkId()))
                        .forEach(chunks::add);
            }
            if (!chunks.isEmpty()) {
                String chapterPath = point.chapterPath() != null && !point.chapterPath().isBlank()
                        ? point.chapterPath()
                        : QuizSourceSupport.chapterPath(
                                chunks.get(0).rawText(), chunks.get(0).fileName());
                topics.add(new Topic(List.copyOf(chunks), chapterPath, null));
            }
        }

        if (topics.size() < count) {
            for (ExamPointRepository.ExamPointRow point : examPointService.listForGeneration(
                    userId, knowledgeBaseId, count - topics.size())) {
                if (topics.size() >= count) {
                    break;
                }
                List<QuizRepository.SourceChunkRow> chunks =
                        findChunksForExamPoint(knowledgeBaseId, point, usedChunkIds);
                if (chunks.isEmpty()) {
                    log.warn("考点检索不到原文，跳过: kbId={}, point={}",
                            knowledgeBaseId, point.pointName());
                    continue;
                }
                String chapterPath = point.chapterPath() != null && !point.chapterPath().isBlank()
                        ? point.chapterPath()
                        : QuizSourceSupport.chapterPath(
                                chunks.get(0).rawText(), chunks.get(0).fileName());
                topics.add(new Topic(List.copyOf(chunks), chapterPath, point));
            }
        }

        if (topics.size() < count) {
            int sampleLimit = Math.max(1, (count - topics.size()) * 2);
            for (QuizRepository.SourceChunkRow chunk
                    : quizRepository.sampleIndexedChunks(knowledgeBaseId, sampleLimit)) {
                if (topics.size() >= count) {
                    break;
                }
                if (!usedChunkIds.add(chunk.chunkId())) {
                    continue;
                }
                topics.add(new Topic(List.of(chunk),
                        QuizSourceSupport.chapterPath(chunk.rawText(), chunk.fileName()), null));
            }
        }
        return topics;
    }

    /** 考点 → 原文：先按考点名做向量检索，再按整条章节路径补一次，最后退回关键词。 */
    private List<QuizRepository.SourceChunkRow> findChunksForExamPoint(
            Long knowledgeBaseId, ExamPointRepository.ExamPointRow point, Set<Long> usedChunkIds) {
        List<QuizRepository.SourceChunkRow> chunks = new ArrayList<>();
        List<String> queries = new ArrayList<>();
        queries.add(point.pointName());
        if (point.chapterPath() != null && !point.chapterPath().isBlank()
                && !point.chapterPath().equals(point.pointName())) {
            queries.add(point.chapterPath());
        }
        for (String query : queries) {
            try {
                vectorSearchService.searchCore(knowledgeBaseId, query, 3).stream()
                        .map(hit -> toSourceChunk(knowledgeBaseId, hit))
                        .filter(chunk -> usedChunkIds.add(chunk.chunkId()))
                        .forEach(chunks::add);
            }
            catch (RuntimeException ex) {
                log.warn("按考点检索失败，尝试下一种方式: point={}, reason={}",
                        point.pointName(), ex.getMessage());
            }
            if (!chunks.isEmpty()) {
                break;
            }
        }
        if (chunks.isEmpty()) {
            quizRepository.findChunksByKeyword(knowledgeBaseId, point.pointName(), 3).stream()
                    .filter(chunk -> usedChunkIds.add(chunk.chunkId()))
                    .forEach(chunks::add);
        }
        return chunks;
    }

    private static ExamPointBrief toBrief(ExamPointRepository.ExamPointRow point) {
        if (point == null) {
            return null;
        }
        ExamPointImportance importance = ExamPointImportance.parse(point.importance());
        List<String> types = point.questionTypes() == null || point.questionTypes().isBlank()
                ? List.of("SINGLE_CHOICE")
                : List.of(point.questionTypes().split(","));
        return new ExamPointBrief(
                point.pointName(),
                importance == null ? point.importance() : importance.label(),
                types);
    }

    private static QuizRepository.SourceChunkRow toSourceChunk(Long knowledgeBaseId,
                                                               SearchResultResponse hit) {
        return new QuizRepository.SourceChunkRow(
                hit.chunkId(), hit.documentId(), knowledgeBaseId, hit.fileName(), 0, hit.text());
    }

    private static QuizRepository.NewQuestion toNewQuestion(
            Long userId, Long knowledgeBaseId,
            QuizQuestionParser.ParsedQuestion parsed, ResolvedLlmConfig config,
            ExamPointRepository.ExamPointRow examPoint) {
        QuizRepository.SourceChunkRow chunk = parsed.matchedChunk();
        QuizQuestionDraft draft = parsed.draft();
        return new QuizRepository.NewQuestion(
                userId, knowledgeBaseId,
                chunk.documentId(), chunk.chunkId(), chunk.fileName(),
                QuizSourceSupport.excerpt(chunk.rawText()), draft.sourceQuote(),
                QuestionType.CHOICE.name(), draft.stem(), parsed.stemHash(),
                JSON.writeValueAsString(draft.options()), draft.answer(), null,
                draft.explanation(), draft.tag(), draft.chapterPath(),
                QuizPromptBuilder.PROMPT_VERSION, config.profileId(), config.config().model(),
                examPoint == null ? null : examPoint.id(),
                examPoint == null ? null : examPoint.importance());
    }

    private static String brief(String value) {
        return truncate(value == null ? "" : value.strip(), MAX_FAILURE_BRIEF);
    }

    private static String safeMessage(RuntimeException ex) {
        return ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private record Topic(List<QuizRepository.SourceChunkRow> chunks, String chapterPath,
                         ExamPointRepository.ExamPointRow examPoint) {

        String primaryFileName() {
            return chunks.isEmpty() ? null : chunks.get(0).fileName();
        }
    }
}
