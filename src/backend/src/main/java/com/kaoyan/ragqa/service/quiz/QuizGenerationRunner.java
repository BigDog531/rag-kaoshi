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
    /** 主主题用完后，最多再补几轮随机片段；每轮按缺口数量补，避免无限重试烧 token。 */
    private static final int MAX_RESERVE_ROUNDS = 3;
    /** 总尝试次数上限：10 题最多 20 次，重复题会被换主题重试，而不是直接丢弃。 */
    private static final int MAX_ATTEMPT_FACTOR = 2;
    /** D103：单题出题输出上限，给推理型模型留出思考空间（不超过常见厂商 4095 上限）。 */
    private static final int QUIZ_OUTPUT_MAX_TOKENS = 4000;
    /**
     * 考点候选放大倍数与上限：考点检索不到原文会被跳过，只按缺口数量取候选时名额不会补，
     * 整批会从「考点驱动」退化成随机片段；多取一批候选让循环能继续往下补。
     */
    private static final int EXAM_POINT_CANDIDATE_FACTOR = 3;
    private static final int MAX_EXAM_POINT_CANDIDATES = 30;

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
        int attempts = 0;
        List<String> failures = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();
        try {
            List<String> knownTags = quizRepository.listKnownTags(
                    userId, knowledgeBaseId, QuizPromptBuilder.MAX_KNOWN_TAGS);
            List<String> recentStems = new ArrayList<>(quizRepository.listRecentStems(
                    userId, knowledgeBaseId, RECENT_STEM_LIMIT));
            LlmCallContext context = new LlmCallContext(
                    userId, knowledgeBaseId, null, LlmCallType.QUIZ_GENERATE);

            List<Topic> topics = buildTopics(userId, knowledgeBaseId, count);
            Set<Long> usedChunkIds = new HashSet<>();
            for (Topic topic : topics) {
                topic.chunks().forEach(chunk -> usedChunkIds.add(chunk.chunkId()));
            }
            int topicIndex = 0;
            int reserveRounds = 0;
            int maxAttempts = count * MAX_ATTEMPT_FACTOR;
            while (generated < count && attempts < maxAttempts) {
                if (topicIndex >= topics.size()) {
                    if (reserveRounds >= MAX_RESERVE_ROUNDS) {
                        break;
                    }
                    reserveRounds++;
                    int before = topics.size();
                    appendRandomTopics(knowledgeBaseId, topics, usedChunkIds,
                            Math.max(1, count - generated));
                    if (topics.size() == before) {
                        break;
                    }
                }
                Topic topic = topics.get(topicIndex++);
                attempts++;
                // 正确答案位置按尝试序号轮换，避免历史数据集中在 B；重复重试也会轮换。
                String targetOption = ANSWER_KEYS.get((attempts - 1) % ANSWER_KEYS.size());
                String userPrompt = QuizPromptBuilder.userPrompt(
                        topic.chunks(), knownTags, topic.chapterPath(), targetOption,
                        toBrief(topic.examPoint()));
                QuizQuestionParser.ParsedQuestion parsed;
                try {
                    parsed = generateWithOneRepair(context, config, topic, userPrompt, targetOption);
                }
                catch (QuizQuestionParseException ex) {
                    failures.add(brief(ex.getMessage()));
                    quizRepository.updateJobCounts(jobId, generated, 0);
                    continue;
                }
                catch (RuntimeException ex) {
                    failures.add("模型调用失败：" + brief(ex.getMessage()));
                    log.warn("出题调用模型失败，停止本批: jobId={}, reason={}", jobId, ex.getMessage());
                    quizRepository.updateJobCounts(jobId, generated, 0);
                    break;
                }

                if (quizRepository.existsStemHash(userId, knowledgeBaseId, parsed.stemHash())) {
                    duplicates.add("题干与已有题目重复：" + brief(parsed.draft().stem()));
                    log.info("出题命中重复题干，换主题补题: jobId={}, stem={}", jobId,
                            brief(parsed.draft().stem()));
                    continue;
                }
                if (findNearDuplicate(parsed.draft().stem(), recentStems) != null) {
                    duplicates.add("题干与已有题目过于相似：" + brief(parsed.draft().stem()));
                    log.info("出题命中近似题干，换主题补题: jobId={}, stem={}", jobId,
                            brief(parsed.draft().stem()));
                    continue;
                }
                try {
                    quizRepository.insertQuestion(toNewQuestion(
                            userId, knowledgeBaseId, parsed, config, topic.examPoint()));
                    generated++;
                    recentStems.add(parsed.draft().stem());
                }
                catch (RuntimeException ex) {
                    failures.add("题目入库失败：" + brief(ex.getMessage()));
                    log.warn("出题入库失败: jobId={}, reason={}", jobId, ex.getMessage());
                }
                quizRepository.updateJobCounts(jobId, generated, 0);
            }

            int missing = Math.max(0, count - generated);
            List<String> reasons = new ArrayList<>(failures);
            if (missing > 0) {
                reasons.addAll(duplicates);
            }
            if (missing > 0 && reasons.isEmpty()) {
                reasons.add("可用资料不足，没能生成目标数量");
            }
            String status = missing == 0 ? "SUCCEEDED" : (generated > 0 ? "PARTIAL" : "FAILED");
            String errorMessage = missing == 0
                    ? null
                    : truncate(String.join("；", reasons), MAX_ERROR_MESSAGE);
            quizRepository.updateJobCounts(jobId, generated, missing);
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
        // D103：出题 JSON 含题干/四选项/答案/解析/标签，默认 2048 在推理型模型上易被思考过程占满而返回空正文
        ChatResult first = llmGateway.chat(
                context, new ChatRequest(systemPrompt, userPrompt, null, List.of(),
                        QUIZ_OUTPUT_MAX_TOKENS), config);
        try {
            return questionParser.parse(
                    first.content(), topic.chunks(), topic.primaryFileName(), targetOption);
        }
        catch (QuizQuestionParseException firstFailure) {
            String repairPrompt = QuizPromptBuilder.repairPrompt(userPrompt, firstFailure.getMessage());
            ChatResult repaired = llmGateway.chat(
                    context, new ChatRequest(systemPrompt, repairPrompt, null, List.of(),
                            QUIZ_OUTPUT_MAX_TOKENS), config);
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
        List<float[]> weakVectors = embedQueriesOrNull(
                weakPoints.stream().map(QuizRepository.WeakPointRow::tag).toList());
        for (int i = 0; i < weakPoints.size(); i++) {
            QuizRepository.WeakPointRow point = weakPoints.get(i);
            List<QuizRepository.SourceChunkRow> chunks = new ArrayList<>();
            try {
                List<SearchResultResponse> hits = weakVectors == null
                        ? vectorSearchService.searchCore(knowledgeBaseId, point.tag(), 3)
                        : vectorSearchService.searchCore(
                                knowledgeBaseId, point.tag(), 3, weakVectors.get(i));
                hits.stream()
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
            int remaining = count - topics.size();
            // 多取候选：个别考点检索不到原文被跳过后，后面的候选能补上名额，而不是直接掉到随机抽样
            List<ExamPointRepository.ExamPointRow> candidates = examPointService.listForGeneration(
                    userId, knowledgeBaseId,
                    Math.min(MAX_EXAM_POINT_CANDIDATES, remaining * EXAM_POINT_CANDIDATE_FACTOR));
            List<float[]> pointVectors = embedQueriesOrNull(candidates.stream()
                    .map(ExamPointRepository.ExamPointRow::pointName).toList());
            for (int i = 0; i < candidates.size(); i++) {
                if (topics.size() >= count) {
                    break;
                }
                ExamPointRepository.ExamPointRow point = candidates.get(i);
                List<QuizRepository.SourceChunkRow> chunks = findChunksForExamPoint(
                        knowledgeBaseId, point, usedChunkIds,
                        pointVectors == null ? null : pointVectors.get(i));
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

    /**
     * 主主题队列用完后按缺口补随机片段。
     * 重复题不是失败：换一个新片段再出一次，直到补齐目标数量或用完尝试次数。
     */
    private void appendRandomTopics(Long knowledgeBaseId, List<Topic> topics,
                                    Set<Long> usedChunkIds, int need) {
        if (need <= 0) {
            return;
        }
        int added = 0;
        // 多取一些候选：已用片段越多，随机样本越容易全落在已用集合里。
        int sampleLimit = Math.max(need * 2 + usedChunkIds.size(), 6);
        for (QuizRepository.SourceChunkRow chunk
                : quizRepository.sampleIndexedChunks(knowledgeBaseId, sampleLimit)) {
            if (added >= need) {
                break;
            }
            if (!usedChunkIds.add(chunk.chunkId())) {
                continue;
            }
            topics.add(new Topic(List.of(chunk),
                    QuizSourceSupport.chapterPath(chunk.rawText(), chunk.fileName()), null));
            added++;
        }
    }

    /**
     * 考点 → 原文：先按考点名做向量检索，再按整条章节路径补一次，最后退回关键词。
     * nameVector 为已批量算好的考点名向量；为 null 时回退到逐条 embed，行为与优化前一致。
     */
    private List<QuizRepository.SourceChunkRow> findChunksForExamPoint(
            Long knowledgeBaseId, ExamPointRepository.ExamPointRow point,
            Set<Long> usedChunkIds, float[] nameVector) {
        List<QuizRepository.SourceChunkRow> chunks = new ArrayList<>();
        try {
            List<SearchResultResponse> hits = nameVector == null
                    ? vectorSearchService.searchCore(knowledgeBaseId, point.pointName(), 3)
                    : vectorSearchService.searchCore(
                            knowledgeBaseId, point.pointName(), 3, nameVector);
            hits.stream()
                    .map(hit -> toSourceChunk(knowledgeBaseId, hit))
                    .filter(chunk -> usedChunkIds.add(chunk.chunkId()))
                    .forEach(chunks::add);
        }
        catch (RuntimeException ex) {
            log.warn("按考点检索失败，尝试下一种方式: point={}, reason={}",
                    point.pointName(), ex.getMessage());
        }
        if (chunks.isEmpty()
                && point.chapterPath() != null && !point.chapterPath().isBlank()
                && !point.chapterPath().equals(point.pointName())) {
            try {
                vectorSearchService.searchCore(knowledgeBaseId, point.chapterPath(), 3).stream()
                        .map(hit -> toSourceChunk(knowledgeBaseId, hit))
                        .filter(chunk -> usedChunkIds.add(chunk.chunkId()))
                        .forEach(chunks::add);
            }
            catch (RuntimeException ex) {
                log.warn("按章节路径检索失败，尝试关键词兜底: point={}, reason={}",
                        point.pointName(), ex.getMessage());
            }
        }
        if (chunks.isEmpty()) {
            quizRepository.findChunksByKeyword(knowledgeBaseId, point.pointName(), 3).stream()
                    .filter(chunk -> usedChunkIds.add(chunk.chunkId()))
                    .forEach(chunks::add);
        }
        return chunks;
    }

    /**
     * 把一组主题词一次性向量化，供上面的批量检索复用。
     * 返回 null（条数对不上/为空/调用失败）时调用方回退到逐条检索，不改变原有降级路径。
     */
    private List<float[]> embedQueriesOrNull(List<String> queries) {
        if (queries == null || queries.isEmpty()) {
            return null;
        }
        try {
            List<float[]> vectors = vectorSearchService.embedQueries(queries);
            return vectors != null && vectors.size() == queries.size() ? vectors : null;
        }
        catch (RuntimeException ex) {
            log.warn("批量向量化主题词失败，回退逐条检索: reason={}", ex.getMessage());
            return null;
        }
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
