package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.repository.ChunkVectorRepository;
import com.kaoyan.ragqa.repository.ChunkVectorRepository.VectorMatch;
import com.kaoyan.ragqa.service.embedding.EmbeddingException;
import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import com.kaoyan.ragqa.service.quiz.QuizTextNormalizer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 计网六章的覆盖审计 + 召回评测工具，回答「答不准是缺资料还是缺召回」。
 *
 * 评测链路刻意绕过 {@link VectorSearchService}：直接调用
 * {@link ChunkVectorRepository#search} 做纯余弦 top-K，不带 0.4 阈值、不做邻居扩展。
 * 否则低分但正确的块会被阈值提前丢掉，把「召回不足」和「阈值太高」混成一个数字。
 *
 * 金标不用 chunkId 标注：重新解析 / 重灌数据都会重建自增 ID；
 * 改用「文件名 + 标题路径锚点」，一个锚点命中多块时任意一块都算召回成功。
 *
 * 本测试只读业务表，报告写入 docs/proof/retrieval-audit/report.md。
 * 默认 CI 排除（real-model），手动运行：
 * .\mvnw.cmd -B -ntp -Dtest=RetrievalAuditTest -Dgroups=recall-audit test
 */
@Tag("real-model")
@Tag("recall-audit")
@SpringBootTest
class RetrievalAuditTest {

    /**
     * 回归护栏，不是质量目标：首次实测 recall@8 = 21/23 = 0.9130，
     * 按 floor(0.9130*20)/20 - 0.05 = 0.85 校准，给题干微调与数据重灌留 1 题余量。
     */
    private static final double RECALL_AT_8_FLOOR = 0.85;

    private static final int TOP_K = 8;
    private static final int TOP_K_STRICT = 3;

    private static final List<Path> DATA_DIR_CANDIDATES = List.of(
            Paths.get("..", "..", "docs", "proof", "retrieval-audit"),
            Paths.get("docs", "proof", "retrieval-audit"));

    /** 顶层编号段：只认「6. 局域网与广域网」，不认「6.2.1 物理层标准的命名规则」。 */
    private static final Pattern TOP_LEVEL_SEGMENT = Pattern.compile("^\\d+[.、](?!\\d).*");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EmbeddingService embeddingService;

    @Autowired
    private ChunkVectorRepository chunkVectorRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void auditCoverageAndRecall() throws Exception {
        Path dataDir = resolveDataDir();
        Path goldFile = dataDir.resolve("gold-408-network.json");
        Path syllabusFile = dataDir.resolve("syllabus-408.json");
        Assumptions.assumeTrue(Files.exists(goldFile) && Files.exists(syllabusFile),
                "缺少 " + dataDir + " 下的 gold-408-network.json / syllabus-408.json");

        GoldSet gold = objectMapper.readValue(goldFile.toFile(), GoldSet.class);
        Syllabus syllabus = objectMapper.readValue(syllabusFile.toFile(), Syllabus.class);
        assertThat(gold.questions()).as("金标题至少 20 道").hasSizeGreaterThanOrEqualTo(20);
        assertThat(gold.questions()).extracting(GoldQuestion::id).as("题号不能重复")
                .doesNotHaveDuplicates();
        assertThat(gold.topK()).as("JSON 里的 topK 必须与评测口径一致").isEqualTo(TOP_K);

        Long kbId = jdbcTemplate.query(
                "SELECT id FROM knowledge_base WHERE name = ? ORDER BY id LIMIT 1",
                rs -> rs.next() ? rs.getLong(1) : null,
                gold.knowledgeBaseName());
        assertThat(kbId).as("知识库「%s」必须存在", gold.knowledgeBaseName()).isNotNull();

        List<ChunkRow> chunks = loadChunks(kbId);
        assertThat(chunks).as("知识库中没有已入库且有向量的块").isNotEmpty();

        // 1) 锚点解析：把每道题映射到正确段落集合
        Map<String, List<ChunkRow>> chunksByFile = chunks.stream()
                .collect(Collectors.groupingBy(ChunkRow::fileName, LinkedHashMap::new, Collectors.toList()));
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
        catch (EmbeddingException ex) {
            String message = String.valueOf(ex.getMessage());
            if (message.contains("模型文件不存在") || message.contains("tokenizer 文件不存在")) {
                Assumptions.abort("本地 Embedding 模型不可用：" + message
                        + "；先运行 scripts/download-embedding-model.ps1");
            }
            throw ex;
        }
        assertThat(questionVectors).hasSize(gold.questions().size());

        List<QuestionResult> results = new ArrayList<>();
        for (int i = 0; i < gold.questions().size(); i++) {
            GoldQuestion question = gold.questions().get(i);
            Set<Long> goldChunkIds = goldIdsByQuestion.get(question.id());
            List<VectorMatch> matches = chunkVectorRepository.search(kbId, questionVectors.get(i), TOP_K);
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
        long hitAt8 = resolvable.stream().filter(result -> result.hit(TOP_K)).count();
        long hitAt3 = resolvable.stream().filter(result -> result.hit(TOP_K_STRICT)).count();
        double recallAt8 = resolvable.isEmpty() ? 0 : (double) hitAt8 / resolvable.size();
        double recallAt3 = resolvable.isEmpty() ? 0 : (double) hitAt3 / resolvable.size();
        double coverageOfJudged = judged.isEmpty() ? 0 : (double) resolvable.size() / judged.size();
        double coverageOfAll = (double) resolvable.size() / gold.questions().size();

        CoverageReport coverage = auditSyllabus(syllabus, chunks);
        long coveredChapters = coverage.chapters().stream().filter(row -> row.matchingChunks() > 0).count();
        long totalChapters = coverage.chapters().size();
        long coveredTopics = coverage.topics().stream().filter(row -> row.matchingChunks() > 0).count();
        long totalTopics = coverage.topics().size();

        String report = buildReport(gold, kbId, chunks, results, judged, resolvable,
                hitAt8, hitAt3, recallAt8, recallAt3, coverageOfJudged, coverageOfAll,
                coverage, coveredChapters, totalChapters, coveredTopics, totalTopics,
                annotationErrors, unexpectedCoverage);
        Path reportFile = dataDir.resolve("report.md");
        Files.writeString(reportFile, report, StandardCharsets.UTF_8);
        System.out.println(report);
        System.out.println("报告已写入: " + reportFile.toAbsolutePath().normalize());

        // 4) 断言：只看标注正确性 + 召回回归下限，不把当前水平当质量目标
        assertThat(annotationErrors)
                .as("以下锚点解析不到任何块，说明金标标注错误：%s", annotationErrors)
                .isEmpty();
        assertThat(unexpectedCoverage)
                .as("以下 expectMissing 题已能解析到块，说明资料已补齐，请复核后改标注：%s", unexpectedCoverage)
                .isEmpty();
        assertThat(recallAt8)
                .as("recall@8 跌破回归下限 %.2f（未命中：%s）", RECALL_AT_8_FLOOR,
                        resolvable.stream().filter(result -> !result.hit(TOP_K))
                                .map(result -> result.question().id()).toList())
                .isGreaterThanOrEqualTo(RECALL_AT_8_FLOOR);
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

    private String buildReport(GoldSet gold, long kbId, List<ChunkRow> chunks,
                               List<QuestionResult> results, List<QuestionResult> judged,
                               List<QuestionResult> resolvable, long hitAt8, long hitAt3,
                               double recallAt8, double recallAt3, double coverageOfJudged,
                               double coverageOfAll, CoverageReport coverage,
                               long coveredChapters, long totalChapters,
                               long coveredTopics, long totalTopics,
                               List<String> annotationErrors, List<String> unexpectedCoverage) {
        StringBuilder md = new StringBuilder(32 * 1024);
        md.append("# 计算机网络召回与覆盖审计（自动生成）\n\n");
        md.append("> 本文件由 `RetrievalAuditTest` 生成，数字可复现；最终解读见 `docs/proof/sprint13-network-completion.md`。\n\n");
        md.append("- 生成时间：").append(LocalDateTime.now()
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append("\n");
        md.append("- 知识库：").append(gold.knowledgeBaseName()).append("（id=").append(kbId).append("）\n");
        md.append("- 参与审计的块：").append(chunks.size()).append("（仅 INDEXED 且有向量）\n");
        md.append("- 检索方式：纯余弦 top-K，绕过阈值过滤与邻居扩展\n");
        md.append("- topK：").append(TOP_K).append("（另报 top-").append(TOP_K_STRICT).append("）\n");
        md.append("- embedding 维度：").append(embeddingService.dimension()).append("\n");
        md.append("- 金标：").append(gold.questions().size()).append(" 题（应覆盖 ")
                .append(judged.size()).append("，资料缺口对照 ")
                .append(gold.questions().size() - judged.size()).append("）\n");
        md.append("- 考纲：").append(coverage.chapters().size()).append(" 章，已配置考点 ")
                .append(coverage.topics().size()).append(" 个\n");
        boolean passed = annotationErrors.isEmpty() && unexpectedCoverage.isEmpty()
                && recallAt8 >= RECALL_AT_8_FLOOR;
        md.append("- 审计状态：").append(passed ? "PASS"
                : "FAIL（数字仅供排查，先修标注或召回）").append("\n\n");

        String bottleneck = bottleneck(coverageOfJudged, recallAt8);
        md.append("## 一、核心数字\n\n");
        md.append("| 指标 | 数值 | 口径 |\n|---|---|---|\n");
        md.append(String.format(Locale.ROOT, "| 资料覆盖率（应覆盖题） | %d/%d = %.1f%% | 锚点能解析到块的题 / 非缺口题 |\n",
                resolvable.size(), judged.size(), coverageOfJudged * 100));
        md.append(String.format(Locale.ROOT, "| 资料覆盖率（含缺口对照） | %d/%d = %.1f%% | 锚点能解析到块的题 / 全部金标题 |\n",
                resolvable.size(), results.size(), coverageOfAll * 100));
        md.append(String.format(Locale.ROOT, "| recall@%d | %d/%d = %.1f%% | 正确块进入前 %d 的题 / 可解析题 |\n",
                TOP_K, hitAt8, resolvable.size(), recallAt8 * 100, TOP_K));
        md.append(String.format(Locale.ROOT, "| recall@%d | %d/%d = %.1f%% | 正确块进入前 %d 的题 / 可解析题 |\n",
                TOP_K_STRICT, hitAt3, resolvable.size(), recallAt3 * 100, TOP_K_STRICT));
        md.append(String.format(Locale.ROOT, "| 考纲章节覆盖率 | %d/%d = %.1f%% | 至少有一个块命中的章 / 26 章 |\n",
                coveredChapters, totalChapters, percent(coveredChapters, totalChapters)));
        md.append(String.format(Locale.ROOT, "| 已配置考点覆盖率 | %d/%d = %.1f%% | 至少有一个块命中的考点 / 已配置考点 |\n",
                coveredTopics, totalTopics, percent(coveredTopics, totalTopics)));
        md.append("| 主要瓶颈判断 | ").append(bottleneck).append(" | 见第七节判定规则 |\n\n");

        md.append("## 二、分章召回\n\n");
        md.append("| 章节 | 应覆盖题 | 可解析 | recall@").append(TOP_K)
                .append(" | recall@").append(TOP_K_STRICT).append(" |\n|---|---|---|---|---|\n");
        Map<String, List<QuestionResult>> byChapter = judged.stream()
                .collect(Collectors.groupingBy(result -> result.question().chapter(), LinkedHashMap::new, Collectors.toList()));
        for (Map.Entry<String, List<QuestionResult>> entry : byChapter.entrySet()) {
            List<QuestionResult> chapterJudged = entry.getValue();
            List<QuestionResult> chapterResolvable = chapterJudged.stream()
                    .filter(result -> !result.goldChunkIds().isEmpty()).toList();
            long chapterHit8 = chapterResolvable.stream().filter(result -> result.hit(TOP_K)).count();
            long chapterHit3 = chapterResolvable.stream().filter(result -> result.hit(TOP_K_STRICT)).count();
            md.append(String.format(Locale.ROOT, "| %s | %d | %d | %d/%d | %d/%d |\n",
                    entry.getKey(), chapterJudged.size(), chapterResolvable.size(),
                    chapterHit8, chapterResolvable.size(), chapterHit3, chapterResolvable.size()));
        }
        md.append('\n');

        md.append("## 三、逐题明细\n\n");
        md.append("| 题号 | 章节 | 期望锚点 | 命中@").append(TOP_K).append(" | 名次 | Top-1（文件#块, 分数, 标题） |\n");
        md.append("|---|---|---|---|---|---|\n");
        for (QuestionResult result : results) {
            String top1 = result.matches().isEmpty() ? "无结果" : describe(result.matches().get(0));
            String hit = result.question().expectMissing() ? "缺口对照"
                    : (result.hit(TOP_K) ? "是" : "否");
            md.append(String.format(Locale.ROOT, "| %s | %s | %s | %s | %s | %s |\n",
                    result.question().id(), result.question().chapter(), result.question().section(),
                    hit, result.firstHitRank() == 0 ? "-" : result.firstHitRank(), top1));
        }
        md.append('\n');

        md.append("## 四、未命中清单（@").append(TOP_K).append("）\n\n");
        List<QuestionResult> misses = resolvable.stream().filter(result -> !result.hit(TOP_K)).toList();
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
                md.append("- 实际 top-").append(TOP_K).append("：\n");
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
        md.append("### 6.1 四科 26 章\n\n");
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

        md.append("### 6.2 已配置考点（计网六章）\n\n");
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

        md.append("## 七、判定规则与下一步\n\n");
        md.append("- 资料覆盖率低、recall@").append(TOP_K).append(" 高 → 瓶颈是缺资料，按缺口清单补章节。\n");
        md.append("- 资料覆盖率高、recall@").append(TOP_K).append(" 低 → 瓶颈是召回，另立任务调 topK / 阈值 / 关键词混合。\n");
        md.append("- 两者都低 → 先补资料，再复测召回；不要同时改两件事，否则基线不可比。\n");
        md.append("- 本报告是**覆盖上界**：关键词命中不等于语义覆盖，需人工抽查 6.3 的证据块。\n");
        return md.toString();
    }

    private static String bottleneck(double coverage, double recallAt8) {
        boolean coverageOk = coverage >= 0.9;
        boolean recallOk = recallAt8 >= 0.8;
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

    private static Path resolveDataDir() {
        for (Path candidate : DATA_DIR_CANDIDATES) {
            if (Files.isDirectory(candidate)) {
                return candidate.toAbsolutePath().normalize();
            }
        }
        return DATA_DIR_CANDIDATES.get(0).toAbsolutePath().normalize();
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
