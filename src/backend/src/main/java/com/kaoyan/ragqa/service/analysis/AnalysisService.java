package com.kaoyan.ragqa.service.analysis;

import com.kaoyan.ragqa.repository.AnalysisRepository;
import com.kaoyan.ragqa.repository.QuizRepository;
import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.LlmCallContext;
import com.kaoyan.ragqa.service.llm.LlmCallType;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.service.quiz.QuizReviewScheduler;
import com.kaoyan.ragqa.service.retrieval.VectorSearchService;
import com.kaoyan.ragqa.web.dto.AnalysisConfirmRequest;
import com.kaoyan.ragqa.web.dto.AnalysisConfirmResponse;
import com.kaoyan.ragqa.web.dto.AnalysisItemResponse;
import com.kaoyan.ragqa.web.dto.AnalysisRequest;
import com.kaoyan.ragqa.web.dto.AnalysisResponse;
import com.kaoyan.ragqa.web.dto.AnalysisSplitResponse;
import com.kaoyan.ragqa.web.dto.QuizWeakPointResponse;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 外部问答分析：检索原文 → LLM 逐条判定 → 保存预览 → 用户确认后写薄弱点。
 *
 * 关键边界：
 * 1) 检索不到原文直接返回 NOT_COVERED，不调模型（没有依据就不该判对错，也省一次花费）；
 * 2) 预览阶段只写 analysis_record，绝不碰 weak_point（DECISIONS D17）；
 * 3) 确认阶段只写 ERROR 条目，同一标签合并为一次 wrong_count+1（避免一次粘贴刷高计数）；
 * 4) 总体结论由服务端按条目重算，不采信模型自报（DECISIONS D22）。
 */
@Service
public class AnalysisService {

    static final int MIN_QUESTION = 10;
    static final int MAX_QUESTION = 2000;
    static final int MIN_EXTERNAL = 10;
    static final int MAX_EXTERNAL = 8000;
    static final int MAX_USER_ANSWER = 4000;
    static final int MAX_NOTE = 500;
    static final int MAX_CONFIRM_INDEXES = 100;
    static final int TOP_K = AnalysisPromptBuilder.MAX_SOURCE_CHUNKS;
    static final String STATUS_PREVIEW = "PREVIEW";
    static final String STATUS_CONFIRMED = "CONFIRMED";

    private static final String NOT_COVERED_SUMMARY =
            "当前知识库未检索到与题目相关的原文，无法判断对错；可换一个知识库或补充资料后重试。";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final KnowledgeBaseAccessService accessService;
    private final QuizRepository quizRepository;
    private final AnalysisRepository analysisRepository;
    private final VectorSearchService vectorSearchService;
    private final LlmConfigResolver llmConfigResolver;
    private final LlmGateway llmGateway;
    private final AnalysisResultParser parser;

    public AnalysisService(KnowledgeBaseAccessService accessService,
                           QuizRepository quizRepository,
                           AnalysisRepository analysisRepository,
                           VectorSearchService vectorSearchService,
                           LlmConfigResolver llmConfigResolver,
                           LlmGateway llmGateway,
                           AnalysisResultParser parser) {
        this.accessService = accessService;
        this.quizRepository = quizRepository;
        this.analysisRepository = analysisRepository;
        this.vectorSearchService = vectorSearchService;
        this.llmConfigResolver = llmConfigResolver;
        this.llmGateway = llmGateway;
        this.parser = parser;
    }

    public AnalysisSplitResponse split(String text) {
        if (text == null || text.isBlank()) {
            throw badRequest("请先粘贴要分析的内容");
        }
        if (text.length() > AnalysisInputSplitter.MAX_INPUT_CHARS) {
            throw badRequest("粘贴内容最多 " + AnalysisInputSplitter.MAX_INPUT_CHARS
                    + " 字，请分段分析");
        }
        AnalysisInputSplitter.SplitResult result = AnalysisInputSplitter.split(text);
        if (result.question().isBlank()) {
            throw badRequest("没拆出题目，请手动填写三栏后再分析");
        }
        return new AnalysisSplitResponse(result.question(), result.externalAnswer(),
                result.userAnswer(), result.strategy());
    }

    public AnalysisResponse analyze(Long userId, AnalysisRequest request) {
        if (request == null || request.knowledgeBaseId() == null) {
            throw badRequest("请选择知识库");
        }
        accessService.requireOwnedKb(request.knowledgeBaseId(), userId);
        String question = required(request.question(), MIN_QUESTION, MAX_QUESTION, "题目");
        String externalAnswer = required(request.externalAnswer(), MIN_EXTERNAL, MAX_EXTERNAL,
                "待判定内容");
        String userAnswer = optional(request.userAnswer(), MAX_USER_ANSWER, "我的作答");
        String note = optional(request.note(), MAX_NOTE, "备注");

        ResolvedLlmConfig config = llmConfigResolver.resolve(userId);
        if (quizRepository.countIndexedChunks(request.knowledgeBaseId()) == 0) {
            throw badRequest("该知识库还没有已入库的资料，请先上传资料或换一个知识库");
        }

        List<SearchResultResponse> chunks =
                vectorSearchService.searchCore(request.knowledgeBaseId(), question, TOP_K);
        ParsedAnalysis parsed;
        if (chunks.isEmpty()) {
            parsed = notCovered();
        }
        else {
            List<String> knownTags = quizRepository.listKnownTags(
                    userId, request.knowledgeBaseId(), AnalysisPromptBuilder.MAX_KNOWN_TAGS);
            String userPrompt = AnalysisPromptBuilder.userPrompt(
                    question, externalAnswer, userAnswer, note, chunks, knownTags);
            parsed = analyzeWithRepair(userId, request.knowledgeBaseId(), userPrompt, chunks, config);
        }

        Long analysisId = save(userId, request.knowledgeBaseId(), question, externalAnswer,
                userAnswer, note, parsed, config);
        return toResponse(analysisId, parsed);
    }

    @Transactional
    public AnalysisConfirmResponse confirm(Long userId, Long analysisId,
                                           AnalysisConfirmRequest request) {
        if (request == null || request.itemIndexes() == null || request.itemIndexes().isEmpty()) {
            throw badRequest("请选择要写入薄弱点的错误条目");
        }
        if (request.itemIndexes().size() > MAX_CONFIRM_INDEXES) {
            throw badRequest("一次最多确认 " + MAX_CONFIRM_INDEXES + " 条");
        }
        AnalysisRepository.AnalysisRow record = analysisRepository
                .findByIdForUserForUpdate(analysisId, userId)
                .orElseThrow(() -> notFound("分析记录不存在"));
        if (STATUS_CONFIRMED.equals(record.status())) {
            return new AnalysisConfirmResponse(analysisId, true, 0, List.of());
        }

        AnalysisItem[] items = parseItems(record.itemsJson());
        Set<Integer> selected = new LinkedHashSet<>(request.itemIndexes());
        for (Integer index : selected) {
            if (index == null || index < 0 || index >= items.length) {
                throw badRequest("条目下标越界: " + index);
            }
        }

        // 同一标签的多条错误只算一次，避免一次粘贴把 wrong_count 刷高。
        // 用 TreeMap 按标签排序后加锁，保证并发确认时锁顺序一致，避免死锁。
        Map<String, AnalysisItem> byTag = new TreeMap<>();
        for (Integer index : selected) {
            AnalysisItem item = items[index];
            if (item != null && "ERROR".equals(item.verdict())
                    && item.tag() != null && !item.tag().isBlank()) {
                byTag.putIfAbsent(item.tag(), item);
            }
        }
        if (byTag.isEmpty()) {
            // 没有可写入的错误条目就不锁记录，否则会把它标成 CONFIRMED 后永远写不进薄弱点。
            throw badRequest("选中的条目里没有可写入的错误条目");
        }

        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        List<QuizWeakPointResponse> updated = new ArrayList<>(byTag.size());
        for (AnalysisItem item : byTag.values()) {
            quizRepository.insertWeakPointIfAbsent(new QuizRepository.WeakPointValues(
                    userId, record.knowledgeBaseId(), item.tag(), item.chapterPath(), 0, 0, 0,
                    null, null));
            QuizRepository.WeakPointRow current = quizRepository
                    .findWeakPointForUpdate(userId, record.knowledgeBaseId(), item.tag())
                    .orElseThrow(() -> new IllegalStateException("薄弱点初始化失败"));
            QuizReviewScheduler.Decision decision = QuizReviewScheduler.afterWrong(now);
            String chapterPath = item.chapterPath() == null || item.chapterPath().isBlank()
                    ? current.chapterPath()
                    : item.chapterPath();
            int wrongCount = current.wrongCount() + 1;
            quizRepository.updateWeakPoint(current.id(), chapterPath, decision.mastery(),
                    current.correctCount(), wrongCount, now, decision.nextReviewAt());
            updated.add(new QuizWeakPointResponse(
                    current.id(), current.knowledgeBaseId(), current.knowledgeBaseName(),
                    current.tag(), chapterPath, decision.mastery(), current.correctCount(),
                    wrongCount, now, decision.nextReviewAt()));
        }

        analysisRepository.markConfirmed(analysisId);
        return new AnalysisConfirmResponse(analysisId, false, updated.size(), updated);
    }

    private ParsedAnalysis analyzeWithRepair(Long userId, Long knowledgeBaseId,
                                             String userPrompt,
                                             List<SearchResultResponse> chunks,
                                             ResolvedLlmConfig config) {
        LlmCallContext context = new LlmCallContext(userId, knowledgeBaseId, null,
                LlmCallType.ANALYSIS);
        ChatResult first = llmGateway.chat(context,
                new ChatRequest(AnalysisPromptBuilder.systemPrompt(), userPrompt, null),
                config);
        try {
            return parser.parse(first.content(), chunks);
        }
        catch (AnalysisParseException firstFailure) {
            ChatResult retry = llmGateway.chat(context,
                    new ChatRequest(AnalysisPromptBuilder.systemPrompt(),
                            AnalysisPromptBuilder.repairPrompt(userPrompt, firstFailure.getMessage()),
                            null),
                    config);
            try {
                return parser.parse(retry.content(), chunks);
            }
            catch (AnalysisParseException secondFailure) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "模型输出不符合要求：" + secondFailure.getMessage());
            }
        }
    }

    private Long save(Long userId, Long knowledgeBaseId, String question, String externalAnswer,
                      String userAnswer, String note, ParsedAnalysis parsed,
                      ResolvedLlmConfig config) {
        try {
            return analysisRepository.insert(new AnalysisRepository.NewAnalysis(
                    userId, knowledgeBaseId, question, externalAnswer, userAnswer, note,
                    parsed.verdict(), parsed.summary(),
                    JSON.writeValueAsString(parsed.items()),
                    JSON.writeValueAsString(parsed.citations()),
                    parsed.userAnswerComment(), AnalysisPromptBuilder.PROMPT_VERSION,
                    config.profileId(), config.config().model()));
        }
        catch (JacksonException ex) {
            throw new IllegalStateException("分析结果序列化失败", ex);
        }
    }

    private static ParsedAnalysis notCovered() {
        return new ParsedAnalysis("NOT_COVERED", NOT_COVERED_SUMMARY,
                List.of(), List.of(), null);
    }

    private static AnalysisResponse toResponse(Long analysisId, ParsedAnalysis parsed) {
        List<AnalysisItemResponse> items = parsed.items().stream()
                .map(item -> new AnalysisItemResponse(
                        item.index(), item.claim(), item.verdict(), item.sourceQuote(),
                        item.correction(), item.tag(), item.chapterPath(),
                        item.chunkId(), item.documentId(), item.fileName()))
                .toList();
        return new AnalysisResponse(analysisId, STATUS_PREVIEW, parsed.verdict(),
                parsed.summary(), parsed.userAnswerComment(), items, parsed.citations());
    }

    private static AnalysisItem[] parseItems(String json) {
        try {
            AnalysisItem[] items = JSON.readValue(json, AnalysisItem[].class);
            return items == null ? new AnalysisItem[0] : items;
        }
        catch (JacksonException ex) {
            throw new IllegalStateException("分析记录数据损坏", ex);
        }
    }

    private static String required(String value, int min, int max, String label) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.length() < min) {
            throw badRequest(label + "至少 " + min + " 个字");
        }
        if (trimmed.length() > max) {
            throw badRequest(label + "最多 " + max + " 字");
        }
        return trimmed;
    }

    private static String optional(String value, int max, String label) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.length() > max) {
            throw badRequest(label + "最多 " + max + " 字");
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
