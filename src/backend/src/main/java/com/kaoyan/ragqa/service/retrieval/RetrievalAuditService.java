package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.config.AuditProperties;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.ChunkVectorRepository;
import com.kaoyan.ragqa.repository.ChunkVectorRepository.VectorMatch;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.embedding.EmbeddingException;
import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import com.kaoyan.ragqa.service.quiz.QuizTextNormalizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 覆盖审计 + 召回评测（D46 产品化）：上传入库完成后自动跑，也可由测试手动调用。
 *
 * 评测链路刻意绕过 {@link VectorSearchService}：直接调用
 * {@link ChunkVectorRepository#search} 做纯余弦 top-K，不带 0.4 阈值、不做邻居扩展。
 * 否则低分但正确的块会被阈值提前丢掉，把「召回不足」和「阈值太高」混成一个数字。
 *
 * 金标不用 chunkId 标注：重新解析 / 重灌数据都会重建自增 ID；
 * 改用「文件名 + 标题路径锚点」，一个锚点命中多块时任意一块都算召回成功。
 *
 * 本服务只读业务表，报告写入 app.audit.data-dir/report.md；
 * 金标或考纲文件缺失时返回 SKIPPED，不写报告、不报警，避免误报。
 */
@Service
public class RetrievalAuditService {

    private static final Logger log = LoggerFactory.getLogger(RetrievalAuditService.class);

    private static final int TOP_K_STRICT = 3;
    private static final String SYLLABUS_FILE = "syllabus-408.json";
    private static final String REPORT_FILE = "report.md";

    /** 顶层编号段：只认「6. 局域网与广域网」，不认「6.2.1 物理层标准的命名规则」。 */
    private static final Pattern TOP_LEVEL_SEGMENT = Pattern.compile("^\\d+[、.](?!\\d).*");

    private final JdbcTemplate jdbcTemplate;
    private final EmbeddingService embeddingService;
    private final ChunkVectorRepository chunkVectorRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final ObjectMapper objectMapper;
    private final AuditProperties properties;

    public RetrievalAuditService(JdbcTemplate jdbcTemplate,
                                 EmbeddingService embeddingService,
                                 ChunkVectorRepository chunkVectorRepository,
                                 KnowledgeBaseRepository knowledgeBaseRepository,
                                 ObjectMapper objectMapper,
                                 AuditProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.embeddingService = embeddingService;
        this.chunkVectorRepository = chunkVectorRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /**
     * 对指定知识库跑一轮审计。任何审计基础设施问题（金标缺失、Embedding 不可用）
     * 都返回 SKIPPED，不向上抛异常——调用方是异步线程，不能让审计拖垮上传主链路。
     */
    public AuditResult audit(long knowledgeBaseId, String trigger) {
        Path dataDir = Paths.get(properties.dataDir()).toAbsolutePath().normalize();
        Path goldFile = dataDir.resolve(properties.goldFile());
        if (!Files.isRegularFile(goldFile)) {
            return skip(knowledgeBaseId, null, "金标文件不存在：" + goldFile);
        }

        GoldSet gold;
        try {
            gold = objectMapper.readValue(goldFile.toFile(), GoldSet.class);
        }
        catch (JacksonException e) {
            log.warn("自动审计跳过：金标文件无法解析 {}", goldFile, e);
            return skip(knowledgeBaseId, null, "金标文件无法解析：" + goldFile);
        }
        if (gold == null || gold.questions() == null || gold.questions().size() < 20) {
            log.warn("自动审计跳过：金标题不足 20 道，文件={}", goldFile);
            return skip(knowledgeBaseId, null, "金标题不足 20 道：" + goldFile);
        }
        if (gold.topK() <= 0) {
            log.warn("自动审计跳过：金标 topK 非法 {}", goldFile);
            return skip(knowledgeBaseId, null, "金标 topK 非法：" + goldFile);
        }

        Optional<KnowledgeBase> found = knowledgeBaseRepository.findById(knowledgeBaseId);
        if (found.isEmpty()) {
            return skip(knowledgeBaseId, null, "知识库不存在：id=" + knowledgeBaseId);
        }
        KnowledgeBase knowledgeBase = found.get();
        if (!knowledgeBase.getName().equals(gold.knowledgeBaseName())) {
            return skip(knowledgeBaseId, knowledgeBase.getName(),
                    "金标只针对「" + gold.knowledgeBaseName() + "」");
        }

        Set<String> documentFiles = loadDocumentFileNames(knowledgeBaseId);
        boolean targetsThisKb = gold.questions().stream()
                .map(GoldQuestion::expectedFile)
                .anyMatch(documentFiles::contains);
        if (!targetsThisKb) {
            return skip(knowledgeBaseId, knowledgeBase.getName(),
                    "金标指向的资料不在该库");
        }

        List<ChunkRow> chunks = loadChunks(knowledgeBaseId);
        Map<String, List<ChunkRow>> chunksByFile = chunks.stream()
                .collect(Collectors.groupingBy(ChunkRow::fileName, LinkedHashMap::new, Collectors.toList()));

        // 1) 锚点解析：把每道题映射到正确段落集合
        Map<String, Set<Long>> goldIdsByQuestion = new LinkedHashMap<>();
        List<String> annotationErrors = new ArrayList<>();
        List<String> unexpectedCoverage = new ArrayList<>();
        for (GoldQuestion question : gold.questions()) {
            Set<Long> goldChunkIds = chunksByFile.getOrDefault(question.expectedFile(), List.of()).stream()
                    .filter(chunk -> QuizTextNormalizer.contains(chunk.titlePath(), question.anchor()))
                    .map(ChunkRow::id)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            goldIdsByQuestion.put(question.id(), goldChunkIds);
            if (goldChunkIds.isEmpty() && !question.expectMissing()) {
                annotationErrors.add(question.id() + " " + question.anchor());
            }
            if (!goldChunkIds.isEmpty() && question.expectMissing()) {
                unexpectedCoverage.add(question.id() + " " + question.anchor());
            }
        }

        // 2) 批量 embed 题干 → 纯 top-K
        List<float[]> questionVectors;
        try {
            questionVectors = embeddingService.embedBatch(
                    gold.questions().stream().map(GoldQuestion::question).toList());
        }
        catch (EmbeddingException e) {
            log.warn("自动审计跳过：Embedding 不可用（{}）", e.getMessage());
            return skip(knowledgeBaseId, knowledgeBase.getName(), "Embedding 不可用：" + e.getMessage());
        }
        if (questionVectors.size() != gold.questions().size()) {
            log.warn("自动审计跳过：Embedding 返回 {} 条，金标 {} 条",
                    questionVectors.size(), gold.questions().size());
            return skip(knowledgeBaseId, knowledgeBase.getName(), "Embedding 返回条数与金标不一致");
        }

        List<QuestionResult> results = new ArrayList<>();
        for (int i = 0; i < gold.questions().size(); i++) {
            GoldQuestion question = gold.questions().get(i);
            Set<Long> goldChunkIds = goldIdsByQuestion.get(question.id());
            List<VectorMatch> matches = chunkVectorRepository.search(
                    knowledgeBaseId, questionVectors.get(i), gold.topK());
            int firstHitRank = 0;
            for (int rank = 0; rank < matches.size(); rank++) {
                if (goldChunkIds.contains(matches.get(rank).chunkId())) {
                    firstHitRank = rank + 1;
                    break;
                }
            }
            long bodyMentions = chunks.stream()
                    .filter(chunk -> QuizTextNormalizer.contains(chunk.rawText(), question.anchor()))
                    .count();
            results.add(new QuestionResult(question, goldChunkIds, matches, firstHitRank, bodyMentions));
        }

        // 3) 指标
        List<QuestionResult> judged = results.stream()
                .filter(result -> !result.question().expectMissing())
                .toList();
        List<QuestionResult> resolvable = judged.stream()
                .filter(result -> !result.goldChunkIds().isEmpty())
                .toList();
        long hitAtK = resolvable.stream().filter(result -> result.hit(gold.topK())).count();
        long hitAtStrict = resolvable.stream().filter(result -> result.hit(TOP_K_STRICT)).count();
        double recallAtK = resolvable.isEmpty() ? 0 : (double) hitAtK / resolvable.size();
        double recallAtStrict = resolvable.isEmpty() ? 0 : (double) hitAtStrict / resolvable.size();
        double coverageOfJudged = judged.isEmpty() ? 0 : (double) resolvable.size() / judged.size();
        double coverageOfAll = (double) resolvable.size() / gold.questions().size();
        List<String> missedQuestionIds = resolvable.stream()
                .filter(result -> !result.hit(gold.topK()))
                .map(result -> result.question().id())
                .toList();

        Syllabus syllabus = loadSyllabus(dataDir);
        CoverageReport coverage = syllabus == null
                ? new CoverageReport(List.of(), List.of())
                : auditSyllabus(syllabus, chunks);
        long coveredChapters = coverage.chapters().stream().filter(row -> row.matchingChunks() > 0).count();
        long totalChapters = coverage.chapters().size();
        long coveredTopics = coverage.topics().stream().filter(row -> row.matchingChunks() > 0).count();
        long totalTopics = coverage.topics().size();

        boolean passed = annotationErrors.isEmpty() && unexpectedCoverage.isEmpty()
                && recallAtK >= properties.recallFloor();
        String report = buildReport(gold, knowledgeBase, trigger, chunks, results, judged, resolvable,
                hitAtK, hitAtStrict, recallAtK, recallAtStrict, coverageOfJudged, coverageOfAll,
                coverage, coveredChapters, totalChapters, coveredTopics, totalTopics,
                annotationErrors, unexpectedCoverage, syllabus != null, passed, dataDir);
        Path reportFile = writeReport(dataDir.resolve(REPORT_FILE), report);

        AuditResult result = new AuditResult(
                passed ? AuditResult.Status.PASS : AuditResult.Status.FAIL,
                knowledgeBaseId, knowledgeBase.getName(), gold.topK(),
                gold.questions().size(), judged.size(), resolvable.size(),
                (int) hitAtK, (int) hitAtStrict, recallAtK, recallAtStrict,
                List.copyOf(missedQuestionIds), List.copyOf(annotationErrors),
                List.copyOf(unexpectedCoverage), reportFile,
                passed ? "审计通过" : "审计未通过", Instant.now());
        if (passed) {
            log.info("自动审计 PASS: kbId={}, kb={}, recall@{}=({}/{}), 报告={}",
                    knowledgeBaseId, knowledgeBase.getName(), gold.topK(),
                    hitAtK, resolvable.size(), reportFile);
        }
        else {
            log.warn("自动审计 FAIL [AUDIT_ALARM]: kbId={}, kb={}, recall@{}=({}/{}) 低于护栏 {}, "
                            + "未命中={}, 标注异常={}, 缺口题被补齐={}, 报告={}",
                    knowledgeBaseId, knowledgeBase.getName(), gold.topK(),
                    hitAtK, resolvable.size(), properties.recallFloor(),
                    missedQuestionIds, annotationErrors, unexpectedCoverage, reportFile);
        }
        return result;
    }

    private AuditResult skip(long knowledgeBaseId, String knowledgeBaseName, String message) {
        log.info("自动审计跳过: kbId={}, kb={}, reason={}", knowledgeBaseId, knowledgeBaseName, message);
        return AuditResult.skipped(knowledgeBaseId, knowledgeBaseName, message);
    }

    private Syllabus loadSyllabus(Path dataDir) {
        Path syllabusFile = dataDir.resolve(SYLLABUS_FILE);
        if (!Files.isRegularFile(syllabusFile)) {
            return null;
        }
        try {
            return objectMapper.readValue(syllabusFile.toFile(), Syllabus.class);
        }
        catch (JacksonException e) {
            log.warn("考纲文件无法解析，跳过章节覆盖统计: {}", syllabusFile, e);
            return null;
        }
    }

    private Set<String> loadDocumentFileNames(long knowledgeBaseId) {
        return new LinkedHashSet<>(jdbcTemplate.query(
                "SELECT DISTINCT file_name FROM document WHERE knowledge_base_id = ?",
                (rs, rowNum) -> rs.getString("file_name"),
                knowledgeBaseId));
    }

    private List<ChunkRow> loadChunks(long knowledgeBaseId) {
        return jdbcTemplate.query("""
                        SELECT c.id, c.document_id, c.chunk_index, c.raw_text, d.file_name
                        FROM chunk c
                        JOIN document d ON d.id = c.document_id
                        WHERE c.knowledge_base_id = ?
                          AND d.status = 'INDEXED'
                          AND c.embedding IS NOT NULL
                          AND c.raw_text IS NOT NULL
                        ORDER BY c.document_id, c.chunk_index
                        """,
                (rs, rowNum) -> new ChunkRow(
                        rs.getLong("id"),
                        rs.getLong("document_id"),
                        rs.getInt("chunk_index"),
                        rs.getString("file_name"),
                        firstLine(rs.getString("raw_text")),
                        rs.getString("raw_text")),
                knowledgeBaseId);
    }

    private CoverageReport auditSyllabus(Syllabus syllabus, List<ChunkRow> chunks) {
        List<ChapterCoverage> chapterRows = new ArrayList<>();
        List<TopicCoverage> topicRows = new ArrayList<>();
        for (SyllabusSubject subject : syllabus.subjects()) {
            for (SyllabusChapter chapter : subject.chapters()) {
                int matchingChunks = 0;
                String evidence = "";
                for (ChunkRow chunk : chunks) {
                    List<String> topLevelSegments = topLevelSegments(chunk.titlePath());
                    String matchedSegment = topLevelSegments.stream()
                            .filter(segment -> containsAny(segment, chapter.keywords()))
                            .findFirst()
                            .orElse(null);
                    if (matchedSegment != null) {
                        matchingChunks++;
                        if (evidence.isEmpty()) {
                            evidence = chunk.fileName() + "#" + chunk.chunkIndex() + " " + matchedSegment;
                        }
                    }
                }
                chapterRows.add(new ChapterCoverage(subject.subject(), chapter.chapter(),
                        matchingChunks, evidence));
                if (chapter.topics() == null) {
                    continue;
                }
                for (SyllabusTopic topic : chapter.topics()) {
                    long topicMatches = chunks.stream()
                            .filter(chunk -> containsAny(pathExcludingTitle(chunk.titlePath()), topic.keywords()))
                            .count();
                    topicRows.add(new TopicCoverage(subject.subject(), chapter.chapter(),
                            topic.topic(), topicMatches));
                }
            }
        }
        return new CoverageReport(chapterRows, topicRows);
    }

    private String buildReport(GoldSet gold, KnowledgeBase knowledgeBase, String trigger,
                               List<ChunkRow> chunks, List<QuestionResult> results,
                               List<QuestionResult> judged, List<QuestionResult> resolvable,
                               long hitAtK, long hitAtStrict, double recallAtK, double recallAtStrict,
                               double coverageOfJudged, double coverageOfAll,
                               CoverageReport coverage, long coveredChapters, long totalChapters,
                               long coveredTopics, long totalTopics,
                               List<String> annotationErrors, List<String> unexpectedCoverage,
                               boolean syllabusAvailable, boolean passed, Path dataDir) {
        StringBuilder md = new StringBuilder(32 * 1024);
        md.append("# 408 四科召回与覆盖审计（自动生成）\n\n");
        md.append("> 本文件由 `RetrievalAuditService` 生成；触发：")
                .append("upload".equals(trigger) ? "上传入库完成后自动触发" : "手动测试触发")
                .append("。章节级解读见 `docs/proof/` 下的 sprint 报告。\n\n");
        md.append("- 生成时间：").append(LocalDateTime.now()
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append("\n");
        md.append("- 知识库：").append(knowledgeBase.getName())
                .append("（id=").append(knowledgeBase.getId()).append("）\n");
        md.append("- 金标目录：").append(dataDir).append("\n");
        md.append("- 参与审计的块：").append(chunks.size()).append("（仅 INDEXED 且有向量）\n");
        md.append("- 检索方式：纯余弦 top-K，绕过阈值过滤与邻居扩展\n");
        md.append("- topK：").append(gold.topK()).append("（另报 top-").append(TOP_K_STRICT).append("）\n");
        md.append("- embedding 维度：").append(embeddingService.dimension()).append("\n");
        md.append("- 金标：").append(gold.questions().size()).append(" 题（应覆盖 ")
                .append(judged.size()).append("，资料缺口对照 ")
                .append(gold.questions().size() - judged.size()).append("）\n");
        md.append("- 考纲：").append(syllabusAvailable
                        ? coverage.chapters().size() + " 章，已配置考点 " + coverage.topics().size() + " 个"
                        : "未找到 " + SYLLABUS_FILE + "，本节跳过")
                .append("\n");
        md.append("- 回归护栏：recall@").append(gold.topK()).append(" ≥ ")
                .append(String.format(Locale.ROOT, "%.2f", properties.recallFloor())).append("\n");
        md.append("- 审计状态：").append(passed ? "PASS"
                : "FAIL（数字仅供排查，先修标注或召回）").append("\n\n");

        String bottleneck = bottleneck(coverageOfJudged, recallAtK);
        md.append("## 一、核心数字\n\n");
        md.append("| 指标 | 数值 | 口径 |\n|---|---|---|\n");
        md.append(String.format(Locale.ROOT, "| 资料覆盖率（应覆盖题） | %d/%d = %.1f%% | 锚点能解析到块的题 / 非缺口题 |\n",
                resolvable.size(), judged.size(), coverageOfJudged * 100));
        md.append(String.format(Locale.ROOT, "| 资料覆盖率（含缺口对照） | %d/%d = %.1f%% | 锚点能解析到块的题 / 全部金标题 |\n",
                resolvable.size(), results.size(), coverageOfAll * 100));
        md.append(String.format(Locale.ROOT, "| recall@%d | %d/%d = %.1f%% | 正确块进入前 %d 的题 / 可解析题 |\n",
                gold.topK(), hitAtK, resolvable.size(), recallAtK * 100, gold.topK()));
        md.append(String.format(Locale.ROOT, "| recall@%d | %d/%d = %.1f%% | 正确块进入前 %d 的题 / 可解析题 |\n",
                TOP_K_STRICT, hitAtStrict, resolvable.size(), recallAtStrict * 100, TOP_K_STRICT));
        md.append(String.format(Locale.ROOT, "| 考纲章节覆盖率 | %d/%d = %.1f%% | 至少有一个块命中的章 / %d 章 |\n",
                coveredChapters, totalChapters, percent(coveredChapters, totalChapters), totalChapters));
        md.append(String.format(Locale.ROOT, "| 已配置考点覆盖率 | %d/%d = %.1f%% | 至少有一个块命中的考点 / 已配置考点 |\n",
                coveredTopics, totalTopics, percent(coveredTopics, totalTopics)));
        md.append("| 主要瓶颈判断 | ").append(bottleneck).append(" | 见第七节判定规则 |\n\n");

        md.append("## 二、分章召回与每章通过数 N（D47）\n\n");
        md.append("> N 口径：N = ceil(")
                .append(String.format(Locale.ROOT, "%.2f", properties.recallFloor()))
                .append(" × 该章可锚定题数)，最少 1；「真题标注」只统计 source 含「真题」且可解析的金标题，")
                .append("作为可用真题样本量披露，不虚构年份与题号。\n\n");
        md.append("| 章节 | 应覆盖题 | 可解析 | 其中真题标注 | 每章通过数 N | 通过@")
                .append(gold.topK()).append(" | recall@").append(TOP_K_STRICT).append(" | 结论 |\n")
                .append("|---|---|---|---|---|---|---|---|\n");
        Map<String, List<QuestionResult>> byChapter = judged.stream()
                .collect(Collectors.groupingBy(
                        result -> result.question().chapter() == null
                                ? "未标注章节" : result.question().chapter(),
                        LinkedHashMap::new, Collectors.toList()));
        List<String> chapterAlarms = new ArrayList<>();
        int chapterTargetsMet = 0;
        int chapterWithSamples = 0;
        for (Map.Entry<String, List<QuestionResult>> entry : byChapter.entrySet()) {
            List<QuestionResult> chapterJudged = entry.getValue();
            List<QuestionResult> chapterResolvable = chapterJudged.stream()
                    .filter(result -> !result.goldChunkIds().isEmpty()).toList();
            long chapterHitK = chapterResolvable.stream().filter(result -> result.hit(gold.topK())).count();
            long chapterHitStrict = chapterResolvable.stream().filter(result -> result.hit(TOP_K_STRICT)).count();
            long realQuestions = chapterResolvable.stream()
                    .filter(result -> result.question().source() != null
                            && result.question().source().contains("真题"))
                    .count();
            int chapterTarget = chapterTarget(chapterResolvable.size());
            boolean chapterPassed = chapterResolvable.isEmpty() || chapterHitK >= chapterTarget;
            if (!chapterResolvable.isEmpty()) {
                chapterWithSamples++;
                if (chapterPassed) {
                    chapterTargetsMet++;
                }
            }
            if (!chapterPassed) {
                chapterAlarms.add(entry.getKey() + "（" + chapterHitK + "/" + chapterTarget + "）");
                log.warn("[CHAPTER_ALARM] kbId={}, chapter={}, 实际通过 {}/{}, 每章 N={}",
                        knowledgeBase.getId(), entry.getKey(), chapterHitK, chapterTarget, chapterTarget);
            }
            md.append(String.format(Locale.ROOT,
                    "| %s | %d | %d | %d | %s | %d/%d | %d/%d | %s |\n",
                    entry.getKey(), chapterJudged.size(), chapterResolvable.size(), realQuestions,
                    chapterResolvable.isEmpty() ? "-" : String.valueOf(chapterTarget),
                    chapterHitK, chapterResolvable.size(),
                    chapterHitStrict, chapterResolvable.size(),
                    chapterResolvable.isEmpty() ? "无可锚定样本" : (chapterPassed ? "达标" : "未达标")));
        }
        md.append("\n- 分章通过数 N：").append(chapterTargetsMet).append("/").append(chapterWithSamples)
                .append(" 个可评测章达标；").append(byChapter.size() - chapterWithSamples)
                .append(" 章无可锚定样本");
        if (!chapterAlarms.isEmpty()) {
            md.append("；未达标：").append(String.join("、", chapterAlarms));
        }
        md.append("。\n\n");

        md.append("## 三、逐题明细\n\n");
        md.append("| 题号 | 章节 | 期望锚点 | 命中@").append(gold.topK())
                .append(" | 名次 | Top-1（文件#块, 分数, 标题） |\n");
        md.append("|---|---|---|---|---|---|\n");
        for (QuestionResult result : results) {
            String top1 = result.matches().isEmpty() ? "无结果" : describe(result.matches().get(0));
            String hit = result.question().expectMissing() ? "缺口对照"
                    : (result.hit(gold.topK()) ? "是" : "否");
            md.append(String.format(Locale.ROOT, "| %s | %s | %s | %s | %s | %s |\n",
                    result.question().id(), result.question().chapter(), result.question().section(),
                    hit, result.firstHitRank() == 0 ? "-" : result.firstHitRank(), top1));
        }
        md.append('\n');

        md.append("## 四、未命中清单（@").append(gold.topK()).append("）\n\n");
        List<QuestionResult> misses = resolvable.stream().filter(result -> !result.hit(gold.topK())).toList();
        if (misses.isEmpty()) {
            md.append("无。\n\n");
        }
        else {
            for (QuestionResult miss : misses) {
                md.append("### ").append(miss.question().id()).append(' ')
                        .append(miss.question().section()).append("\n\n");
                md.append("- 题干：").append(miss.question().question()).append("\n");
                md.append("- 期望锚点：`").append(miss.question().anchor()).append("`，正确块：")
                        .append(miss.goldChunkIds()).append("\n");
                md.append("- 实际 top-").append(gold.topK()).append("：\n");
                for (int i = 0; i < miss.matches().size(); i++) {
                    md.append("  ").append(i + 1).append(". ").append(describe(miss.matches().get(i))).append("\n");
                }
                md.append('\n');
            }
        }

        md.append("## 五、资料缺口\n\n");
        md.append("### 5.1 缺口对照题（expectMissing）\n\n");
        md.append("> 口径：只看标题路径能否解析到独立段落；「正文提及」只作补充，不等于有完整讲解。\n\n");
        for (QuestionResult result : results) {
            if (!result.question().expectMissing()) {
                continue;
            }
            md.append("- ").append(result.question().id()).append(' ')
                    .append(result.question().section()).append("：标题路径命中 ")
                    .append(result.goldChunkIds().size()).append(" 块，正文提及 ")
                    .append(result.bodyMentions()).append(" 块；")
                    .append(result.question().note());
            if (result.bodyMentions() > 0) {
                md.append("（有顺带提及，但没有独立标题章节）");
            }
            md.append("\n");
        }
        md.append("\n### 5.2 标注错误 / 异常\n\n");
        md.append("- 解析不到的非缺口题：").append(annotationErrors.isEmpty() ? "无" : annotationErrors).append("\n");
        md.append("- 缺口题却被补齐：").append(unexpectedCoverage.isEmpty() ? "无" : unexpectedCoverage).append("\n\n");

        md.append("## 六、考纲覆盖\n\n");
        if (!syllabusAvailable) {
            md.append("未找到 `").append(SYLLABUS_FILE).append("`，本节跳过。\n\n");
        }
        else {
            md.append("### 6.1 考纲章节（").append(totalChapters).append(" 章）\n\n");
            md.append("| 科目 | 章 | 命中块数 | 结论 |\n|---|---|---|---|\n");
            for (ChapterCoverage row : coverage.chapters()) {
                md.append(String.format(Locale.ROOT, "| %s | %s | %d | %s |\n",
                        row.subject(), row.chapter(), row.matchingChunks(),
                        row.matchingChunks() > 0 ? "已覆盖" : "未覆盖"));
            }
            md.append('\n');
            md.append("未覆盖章节：");
            String missingChapters = coverage.chapters().stream()
                    .filter(row -> row.matchingChunks() == 0)
                    .map(row -> row.subject() + " / " + row.chapter())
                    .collect(Collectors.joining("、"));
            md.append(missingChapters.isEmpty() ? "无" : missingChapters).append("\n\n");

            md.append("### 6.2 已配置考点\n\n");
            md.append("| 章节 | 考点 | 命中块数 | 结论 |\n|---|---|---|---|\n");
            for (TopicCoverage row : coverage.topics()) {
                md.append(String.format(Locale.ROOT, "| %s | %s | %d | %s |\n",
                        row.chapter(), row.topic(), row.matchingChunks(),
                        row.matchingChunks() > 0 ? "已覆盖" : "未覆盖"));
            }
            md.append('\n');
            md.append("未覆盖考点：");
            String missingTopics = coverage.topics().stream()
                    .filter(row -> row.matchingChunks() == 0)
                    .map(TopicCoverage::topic)
                    .collect(Collectors.joining("、"));
            md.append(missingTopics.isEmpty() ? "无" : missingTopics).append("\n\n");

            md.append("### 6.3 章节命中证据（供人工抽查）\n\n");
            md.append("章节匹配只看标题路径的顶层编号段（如「6. 局域网与广域网」），");
            md.append("避免「6.2.1 物理层标准的命名规则」把「物理层」章误判为已覆盖；");
            md.append("考点匹配会先去掉文档标题段，避免标题里罗列的考点让所有块都命中。\n\n");
            coverage.chapters().stream()
                    .filter(row -> row.matchingChunks() > 0)
                    .forEach(row -> md.append("- ").append(row.subject()).append(" / ")
                            .append(row.chapter()).append("：").append(row.evidence())
                            .append("（共 ").append(row.matchingChunks()).append(" 块）\n"));
            md.append('\n');
        }

        md.append("## 七、判定规则与下一步\n\n");
        md.append("- 资料覆盖率低、recall@").append(gold.topK()).append(" 高 → 瓶颈是缺资料，按缺口清单补章节。\n");
        md.append("- 资料覆盖率高、recall@").append(gold.topK()).append(" 低 → 瓶颈是召回，另立任务调 topK / 阈值 / 关键词混合。\n");
        md.append("- 两者都低 → 先补资料，再复测召回；不要同时改两件事，否则基线不可比。\n");
        md.append("- 本报告是**覆盖上界**：关键词命中不等于语义覆盖，需人工抽查 6.3 的证据块。\n");
        return md.toString();
    }

    /** 先写临时文件再替换，避免前端或人工读到写了一半的报告。 */
    private Path writeReport(Path reportFile, String report) {
        try {
            Path parent = reportFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path temp = Files.createTempFile(parent, "report-", ".md.tmp");
            Files.writeString(temp, report, StandardCharsets.UTF_8);
            try {
                Files.move(temp, reportFile,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
            catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, reportFile, StandardCopyOption.REPLACE_EXISTING);
            }
            return reportFile;
        }
        catch (IOException e) {
            log.error("审计报告写入失败: {}", reportFile, e);
            return null;
        }
    }

    /** D47 每章通过数 N：把全局召回护栏折算到单章，最少 1 题；无可锚定样本时为 0。 */
    private int chapterTarget(int resolvableCount) {
        return chapterTarget(resolvableCount, properties.recallFloor());
    }

    static int chapterTarget(int resolvableCount, double recallFloor) {
        if (resolvableCount <= 0) {
            return 0;
        }
        return Math.max(1, (int) Math.ceil(resolvableCount * recallFloor));
    }

    private static String bottleneck(double coverage, double recall) {
        boolean coverageOk = coverage >= 0.9;
        boolean recallOk = recall >= 0.8;
        if (coverageOk && recallOk) {
            return "两者都达标（现有资料范围内）";
        }
        if (!coverageOk && !recallOk) {
            return "资料与召回都有缺口：先补资料，再复测召回";
        }
        return coverageOk ? "缺召回：资料在库里，但正确块进不了 top-8" : "缺资料：锚点解析不到块";
    }

    private static String describe(VectorMatch match) {
        return String.format(Locale.ROOT, "%s#%d（%.4f，%s）",
                match.fileName(), match.chunkIndex(), match.score(), lastSegment(firstLine(match.text())));
    }

    private static String firstLine(String rawText) {
        int newline = rawText.indexOf('\n');
        return (newline < 0 ? rawText : rawText.substring(0, newline)).trim();
    }

    private static String lastSegment(String titlePath) {
        String[] segments = titlePath.split(" > ");
        return segments[segments.length - 1].trim();
    }

    private static List<String> topLevelSegments(String titlePath) {
        String[] segments = titlePath.split(" > ");
        return Arrays.stream(segments, 1, segments.length)
                .map(String::trim)
                .filter(segment -> TOP_LEVEL_SEGMENT.matcher(segment).matches())
                .toList();
    }

    /**
     * 去掉文档标题段：数据链路层文档的标题把所有考点都列了一遍
     * （组帧 / 差错控制 / 流量控制 / …），保留它会让每个考点都“命中”全部块。
     */
    private static String pathExcludingTitle(String titlePath) {
        String[] segments = titlePath.split(" > ");
        if (segments.length <= 1) {
            return "";
        }
        return String.join(" > ", Arrays.copyOfRange(segments, 1, segments.length));
    }

    private static boolean containsAny(String text, List<String> keywords) {
        return keywords != null && keywords.stream()
                .anyMatch(keyword -> QuizTextNormalizer.contains(text, keyword));
    }

    private static double percent(long numerator, long denominator) {
        return denominator == 0 ? 0 : (double) numerator / denominator * 100;
    }

    /** 审计结果：测试与日志都从这里取数字，避免“报告里一个数、日志里另一个数”。 */
    public record AuditResult(
            Status status,
            long knowledgeBaseId,
            String knowledgeBaseName,
            int topK,
            int totalQuestions,
            int judgedQuestions,
            int resolvableQuestions,
            int hitAtTopK,
            int hitAtStrictK,
            double recallAtTopK,
            double recallAtStrictK,
            List<String> missedQuestionIds,
            List<String> annotationErrors,
            List<String> unexpectedCoverage,
            Path reportFile,
            String message,
            Instant generatedAt) {

        public enum Status {
            PASS,
            FAIL,
            SKIPPED
        }

        static AuditResult skipped(long knowledgeBaseId, String knowledgeBaseName, String message) {
            return new AuditResult(Status.SKIPPED, knowledgeBaseId, knowledgeBaseName, 0,
                    0, 0, 0, 0, 0, 0, 0, List.of(), List.of(), List.of(), null,
                    message, Instant.now());
        }
    }

    record GoldQuestion(String id, String chapter, String section, String expectedFile, String anchor,
                        String question, String source, boolean expectMissing, String note) {
    }

    record GoldSet(String knowledgeBaseName, int topK, List<GoldQuestion> questions) {
    }

    record SyllabusTopic(String topic, List<String> keywords) {
    }

    record SyllabusChapter(String chapter, List<String> keywords, List<SyllabusTopic> topics) {
    }

    record SyllabusSubject(String subject, List<SyllabusChapter> chapters) {
    }

    record Syllabus(List<SyllabusSubject> subjects) {
    }

    record ChunkRow(long id, long documentId, int chunkIndex, String fileName,
                    String titlePath, String rawText) {
    }

    record QuestionResult(GoldQuestion question, Set<Long> goldChunkIds,
                          List<VectorMatch> matches, int firstHitRank, long bodyMentions) {
        boolean hit(int k) {
            return firstHitRank > 0 && firstHitRank <= k;
        }
    }

    record ChapterCoverage(String subject, String chapter, int matchingChunks, String evidence) {
    }

    record TopicCoverage(String subject, String chapter, String topic, long matchingChunks) {
    }

    record CoverageReport(List<ChapterCoverage> chapters, List<TopicCoverage> topics) {
    }
}
