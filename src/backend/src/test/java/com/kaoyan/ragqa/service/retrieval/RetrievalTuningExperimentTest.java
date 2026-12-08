package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.repository.ChunkVectorRepository;
import com.kaoyan.ragqa.repository.ChunkVectorRepository.VectorMatch;
import com.kaoyan.ragqa.service.embedding.EmbeddingService;
import com.kaoyan.ragqa.service.retrieval.RetrievalAuditService.GoldQuestion;
import com.kaoyan.ragqa.service.retrieval.RetrievalAuditService.GoldSet;
import com.kaoyan.ragqa.service.quiz.QuizTextNormalizer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * RAG 召回调参实验（手动运行，不进 CI）：只读数据，不改索引、不改阈值配置。
 *
 * 目的：在 Step 2 改数据之前，把「纯余弦 topK / 阈值 / 标题加权」三组参数
 * 在同一份金标上跑一遍，产出一份可复现的对照报告，供人工决定后续默认值。
 *
 * 与 {@link RetrievalAuditService} 的区别：审计只报一个 recall@8 护栏；
 * 这里额外扫 topK、阈值和标题加权 alpha，并输出逐题首命中名次，方便判断
 * 「漏召回」是排序问题还是分数太低。
 *
 * 手动运行（需数据库 + 本地模型就绪）：
 * .\mvnw.cmd -B -ntp -Dtest=RetrievalTuningExperimentTest -Dgroups=recall-audit test
 */
@Tag("real-model")
@Tag("recall-audit")
@SpringBootTest
class RetrievalTuningExperimentTest {

    private static final int EXPECTED_TOP_K = 8;
    private static final double RECALL_AT_8_FLOOR = 0.85;
    private static final int SEARCH_LIMIT = 20;

    private static final int[] K_CANDIDATES = {3, 5, 8, 10, 12};
    private static final double[] THRESHOLDS = {0.30, 0.35, 0.40, 0.45, 0.50};
    private static final double[] ALPHAS = {0.0, 0.01, 0.02, 0.03, 0.05};

    private static final String REPORT_FILE = "tuning-experiment.md";

    private static final List<Path> DATA_DIR_CANDIDATES = List.of(
            Paths.get("..", "..", "docs", "proof", "retrieval-audit"),
            Paths.get("docs", "proof", "retrieval-audit"));

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private EmbeddingService embeddingService;

    @Autowired
    private ChunkVectorRepository chunkVectorRepository;

    @Test
    void runTuningExperiment() throws Exception {
        Path dataDir = resolveDataDir();
        Path goldFile = dataDir.resolve("gold-408-network.json");
        Assumptions.assumeTrue(Files.isRegularFile(goldFile), "缺少 " + goldFile);

        GoldSet gold = objectMapper.readValue(goldFile.toFile(), GoldSet.class);
        assertThat(gold.questions()).as("金标题至少 20 道").isNotNull().hasSizeGreaterThanOrEqualTo(20);
        assertThat(gold.questions()).extracting(GoldQuestion::id).as("题号不能重复")
                .doesNotHaveDuplicates();
        assertThat(gold.topK()).as("JSON 里的 topK 必须与实验口径一致").isEqualTo(EXPECTED_TOP_K);

        Long kbId = jdbcTemplate.query(
                "SELECT id FROM knowledge_base WHERE name = ? ORDER BY id LIMIT 1",
                rs -> rs.next() ? rs.getLong(1) : null,
                gold.knowledgeBaseName());
        assertThat(kbId).as("知识库「%s」必须存在", gold.knowledgeBaseName()).isNotNull();

        List<ChunkRow> chunks = loadChunks(kbId);
        Map<String, List<ChunkRow>> chunksByFile = chunks.stream()
                .collect(Collectors.groupingBy(ChunkRow::fileName, LinkedHashMap::new, Collectors.toList()));

        // 锚点解析：与审计服务同口径，一个锚点命中多块时任意一块都算正确。
        Map<String, Set<Long>> goldIdsByQuestion = new LinkedHashMap<>();
        List<String> annotationErrors = new ArrayList<>();
        for (GoldQuestion question : gold.questions()) {
            Set<Long> goldChunkIds = chunksByFile.getOrDefault(question.expectedFile(), List.of()).stream()
                    .filter(chunk -> QuizTextNormalizer.contains(chunk.titlePath(), question.anchor()))
                    .map(ChunkRow::id)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            goldIdsByQuestion.put(question.id(), goldChunkIds);
            if (goldChunkIds.isEmpty() && !question.expectMissing()) {
                annotationErrors.add(question.id() + " " + question.anchor());
            }
        }
        assertThat(annotationErrors).as("以下非缺口题锚点解析不到块，说明金标标注有问题").isEmpty();

        List<float[]> questionVectors = embeddingService.embedBatch(
                gold.questions().stream().map(GoldQuestion::question).toList());
        assertThat(questionVectors).as("embedding 返回条数必须与题数一致")
                .hasSize(gold.questions().size());

        List<QuestionRun> runs = new ArrayList<>();
        for (int index = 0; index < gold.questions().size(); index++) {
            GoldQuestion question = gold.questions().get(index);
            List<VectorMatch> matches = chunkVectorRepository.search(kbId, questionVectors.get(index), SEARCH_LIMIT);
            runs.add(new QuestionRun(question, goldIdsByQuestion.get(question.id()), matches));
        }

        List<QuestionRun> resolvable = runs.stream()
                .filter(run -> !run.question().expectMissing() && !run.goldChunkIds().isEmpty())
                .toList();
        assertThat(resolvable).as("可解析题不能为空").isNotEmpty();
        assertThat(runs.stream().filter(run -> !run.question().expectMissing())
                .allMatch(run -> !run.goldChunkIds().isEmpty()))
                .as("非缺口题必须能解析到金标块")
                .isTrue();

        List<Integer> baselineRanks = resolvable.stream()
                .map(run -> RetrievalTuningMetrics.firstHitRank(run.matches(), run.goldChunkIds()))
                .toList();
        double recallAt8 = RetrievalTuningMetrics.recallAt(baselineRanks, EXPECTED_TOP_K);
        assertThat(recallAt8).as("recall@%d 跌破护栏 %.2f", EXPECTED_TOP_K, RECALL_AT_8_FLOOR)
                .isGreaterThanOrEqualTo(RECALL_AT_8_FLOOR);

        // 自检：alpha=0 不得改变排序（输入本身是余弦分数降序，稳定排序应原样返回）。
        List<Integer> zeroAlphaRanks = resolvable.stream()
                .map(run -> RetrievalTuningMetrics.firstHitRank(
                        RetrievalTuningMetrics.rerankWithTitleBoost(run.matches(), run.question().question(), 0),
                        run.goldChunkIds()))
                .toList();
        assertThat(RetrievalTuningMetrics.recallAt(zeroAlphaRanks, EXPECTED_TOP_K))
                .as("alpha=0 时 recall 必须与原始排序完全一致")
                .isEqualTo(recallAt8);

        String report = buildReport(gold, kbId, chunks, runs, resolvable, baselineRanks);
        Path reportFile = writeReport(dataDir.resolve(REPORT_FILE), report);
        assertThat(reportFile).as("实验报告必须落盘").isNotNull();

        System.out.println(report);
        System.out.println("调参实验报告已写入：" + reportFile);
    }

    private String buildReport(GoldSet gold, Long kbId, List<ChunkRow> chunks,
                               List<QuestionRun> runs, List<QuestionRun> resolvable,
                               List<Integer> baselineRanks) {
        StringBuilder md = new StringBuilder(32 * 1024);
        md.append("# RAG 召回调参实验（自动生成）\n\n");
        md.append("> 由 `RetrievalTuningExperimentTest` 手动运行生成；实验只读数据，"
                + "不改索引、不改阈值配置。结论区留空给人工填写。\n\n");
        md.append("- 生成时间：").append(LocalDateTime.now()
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append("\n");
        md.append("- 知识库：").append(gold.knowledgeBaseName())
                .append("（id=").append(kbId).append("）\n");
        md.append("- 参与实验的块：").append(chunks.size()).append("（仅 INDEXED 且有向量）\n");
        md.append("- 金标：").append(gold.questions().size()).append(" 题（可解析 ")
                .append(resolvable.size()).append(" 题）\n");
        md.append("- 检索方式：纯余弦 top-").append(SEARCH_LIMIT)
                .append("，不带阈值、不做邻居扩展\n");
        md.append("- embedding 维度：").append(embeddingService.dimension()).append("\n");
        md.append("- 回归护栏：recall@").append(EXPECTED_TOP_K).append(" ≥ ")
                .append(String.format(Locale.ROOT, "%.2f", RECALL_AT_8_FLOOR)).append("\n\n");

        appendBaseline(md, resolvable, baselineRanks);
        appendTopKScan(md, resolvable.size(), baselineRanks);
        appendThresholdScan(md, resolvable);
        appendAlphaScan(md, resolvable, baselineRanks);
        appendQuestionDetails(md, runs);

        md.append("## 六、结论（待人工填写）\n\n");
        md.append("- 阈值取舍：\n");
        md.append("- topK 是否需要调整：\n");
        md.append("- 标题加权是否值得开启（alpha 取多少）：\n");
        md.append("- 下一步动作（Step 2 数据变更前基线）：\n");
        return md.toString();
    }

    private void appendBaseline(StringBuilder md, List<QuestionRun> resolvable, List<Integer> ranks) {
        // 基线表的 recall@K 必须按「进入前 K」计数；只数 rank>0 会把 top-20 内但进不了前 8 的题算成命中。
        long hitCount = ranks.stream().filter(rank -> rank > 0 && rank <= EXPECTED_TOP_K).count();
        long top1Count = ranks.stream().filter(rank -> rank == 1).count();
        double averageRank = ranks.stream().filter(rank -> rank > 0).mapToInt(Integer::intValue)
                .average().orElse(0);
        String missedIds = resolvable.stream()
                .filter(run -> RetrievalTuningMetrics.firstHitRank(run.matches(), run.goldChunkIds()) == 0)
                .map(run -> run.question().id())
                .collect(Collectors.joining("、"));

        md.append("## 一、基线概况\n\n");
        md.append("| 指标 | 数值 | 口径 |\n|---|---|---|\n");
        md.append(String.format(Locale.ROOT, "| 可解析题 | %d | 非缺口且锚点能解析到块 |\n",
                resolvable.size()));
        md.append(String.format(Locale.ROOT, "| recall@%d | %d/%d = %.1f%% | 正确块进入前 %d |\n",
                EXPECTED_TOP_K, hitCount, ranks.size(),
                RetrievalTuningMetrics.recallAt(ranks, EXPECTED_TOP_K) * 100, EXPECTED_TOP_K));
        md.append(String.format(Locale.ROOT, "| top-1 命中 | %d/%d | 首个正确块名次 = 1 |\n",
                top1Count, ranks.size()));
        md.append(String.format(Locale.ROOT, "| 平均首命中名次 | %.2f | 仅命中题，不含未命中 |\n",
                averageRank));
        md.append("| top-").append(SEARCH_LIMIT).append(" 内未命中题号 | ")
                .append(missedIds.isEmpty() ? "无" : missedIds).append(" | 需要看是排序问题还是缺块 |\n\n");
    }

    private void appendTopKScan(StringBuilder md, int resolvableCount, List<Integer> ranks) {
        md.append("## 二、topK 扫描\n\n");
        md.append("> 纯余弦排序不变，只改变截断位置；用来判断扩 topK 是否还有收益。\n\n");
        md.append("| K | 命中题数 | 可解析题数 | recall@K |\n|---|---|---|---|\n");
        for (int k : K_CANDIDATES) {
            long hits = ranks.stream().filter(rank -> rank > 0 && rank <= k).count();
            md.append(String.format(Locale.ROOT, "| %d | %d | %d | %.1f%% |\n",
                    k, hits, resolvableCount, RetrievalTuningMetrics.recallAt(ranks, k) * 100));
        }
        md.append('\n');
    }

    private void appendThresholdScan(StringBuilder md, List<QuestionRun> resolvable) {
        md.append("## 三、阈值扫描\n\n");
        md.append("> 「保留」= 首个正确块的分数 ≥ 阈值；非金标统计只看 top-")
                .append(EXPECTED_TOP_K).append("，仅聚合可解析题。\n\n");
        md.append("| 阈值 | 正确首命中保留 | 保留率 | top-").append(EXPECTED_TOP_K)
                .append(" 非金标超阈值 | top-").append(EXPECTED_TOP_K)
                .append(" 非金标总数 | 非金标超标占比 | 首个正确块最低分 |\n");
        md.append("|---|---|---|---|---|---|---|\n");
        for (double threshold : THRESHOLDS) {
            long retained = resolvable.stream().filter(run ->
                    RetrievalTuningMetrics.correctFirstHitRetained(
                            run.matches(), run.goldChunkIds(), threshold)).count();
            int nonGoldAbove = resolvable.stream().mapToInt(run ->
                    RetrievalTuningMetrics.nonGoldAboveThreshold(
                            run.matches(), run.goldChunkIds(), threshold, EXPECTED_TOP_K)).sum();
            int nonGoldTotal = resolvable.stream().mapToInt(run ->
                    countNonGoldInTopK(run.matches(), run.goldChunkIds(), EXPECTED_TOP_K)).sum();
            OptionalDouble minFirstHitScore = resolvable.stream()
                    .map(run -> firstGoldScore(run.matches(), run.goldChunkIds()))
                    .flatMapToDouble(OptionalDouble::stream)
                    .min();
            md.append(String.format(Locale.ROOT, "| %.2f | %d | %d/%d = %.1f%% | %d | %d | %.1f%% | %s |\n",
                    threshold, retained, retained, resolvable.size(),
                    percent(retained, resolvable.size()), nonGoldAbove, nonGoldTotal,
                    percent(nonGoldAbove, nonGoldTotal),
                    minFirstHitScore.isPresent()
                            ? String.format(Locale.ROOT, "%.4f", minFirstHitScore.getAsDouble()) : "-"));
        }
        md.append('\n');
    }

    private void appendAlphaScan(StringBuilder md, List<QuestionRun> resolvable, List<Integer> baselineRanks) {
        md.append("## 四、标题加权（rerank：score + alpha × 标题二元组覆盖率）\n\n");
        md.append("> 名次变化以 alpha=0 为基线；只列可解析题。alpha=0 时必须无变化。\n\n");
        md.append("| alpha | recall@3 | recall@8 | 名次变化题号 |\n|---|---|---|---|\n");
        for (double alpha : ALPHAS) {
            List<Integer> ranks = new ArrayList<>(resolvable.size());
            List<String> changed = new ArrayList<>();
            for (int index = 0; index < resolvable.size(); index++) {
                QuestionRun run = resolvable.get(index);
                int rank = RetrievalTuningMetrics.firstHitRank(
                        RetrievalTuningMetrics.rerankWithTitleBoost(
                                run.matches(), run.question().question(), alpha),
                        run.goldChunkIds());
                ranks.add(rank);
                if (rank != baselineRanks.get(index)) {
                    changed.add(run.question().id());
                }
            }
            md.append(String.format(Locale.ROOT, "| %.2f | %.1f%% | %.1f%% | %s |\n",
                    alpha,
                    RetrievalTuningMetrics.recallAt(ranks, 3) * 100,
                    RetrievalTuningMetrics.recallAt(ranks, EXPECTED_TOP_K) * 100,
                    changed.isEmpty() ? "无" : String.join("、", changed)));
        }
        md.append('\n');
    }

    private void appendQuestionDetails(StringBuilder md, List<QuestionRun> runs) {
        md.append("## 五、逐题明细\n\n");
        md.append("| 题号 | 章节 | 首命中名次 | 首命中分数 | Top-1（文件#块, 分数, 标题） |\n");
        md.append("|---|---|---|---|---|\n");
        for (QuestionRun run : runs) {
            int rank = RetrievalTuningMetrics.firstHitRank(run.matches(), run.goldChunkIds());
            String firstScore = rank == 0 ? "-"
                    : String.format(Locale.ROOT, "%.4f", run.matches().get(rank - 1).score());
            String top1 = run.matches().isEmpty() ? "无结果" : describe(run.matches().get(0));
            String rankText = rank == 0 ? (run.question().expectMissing() ? "缺口对照" : "未命中") : String.valueOf(rank);
            md.append(String.format(Locale.ROOT, "| %s | %s | %s | %s | %s |\n",
                    run.question().id(), run.question().chapter(), rankText, firstScore, top1));
        }
        md.append('\n');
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
                        RetrievalTuningMetrics.firstLine(rs.getString("raw_text")),
                        rs.getString("raw_text")),
                knowledgeBaseId);
    }

    private static int countNonGoldInTopK(List<VectorMatch> matches, Set<Long> goldChunkIds, int topK) {
        int limit = Math.min(topK, matches.size());
        int count = 0;
        for (int index = 0; index < limit; index++) {
            if (!goldChunkIds.contains(matches.get(index).chunkId())) {
                count++;
            }
        }
        return count;
    }

    private static OptionalDouble firstGoldScore(List<VectorMatch> matches, Set<Long> goldChunkIds) {
        for (VectorMatch match : matches) {
            if (goldChunkIds.contains(match.chunkId())) {
                return OptionalDouble.of(match.score());
            }
        }
        return OptionalDouble.empty();
    }

    private static String describe(VectorMatch match) {
        return String.format(Locale.ROOT, "%s#%d（%.4f，%s）",
                match.fileName(), match.chunkIndex(), match.score(),
                lastSegment(RetrievalTuningMetrics.firstLine(match.text())));
    }

    private static String lastSegment(String titlePath) {
        String[] segments = titlePath.split(" > ");
        return segments[segments.length - 1].trim();
    }

    private static double percent(long numerator, long denominator) {
        return denominator == 0 ? 0 : (double) numerator / denominator * 100;
    }

    /** 先写临时文件再替换，避免实验被中断时留下写了一半的报告。 */
    private static Path writeReport(Path reportFile, String report) {
        try {
            Path parent = reportFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path temp = Files.createTempFile(parent, "tuning-", ".md.tmp");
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
            System.out.println("调参实验报告写入失败：" + reportFile + " -> " + e.getMessage());
            return null;
        }
    }

    private static Path resolveDataDir() {
        for (Path candidate : DATA_DIR_CANDIDATES) {
            if (Files.isDirectory(candidate)) {
                return candidate.toAbsolutePath().normalize();
            }
        }
        return DATA_DIR_CANDIDATES.get(0).toAbsolutePath().normalize();
    }

    private record ChunkRow(long id, long documentId, int chunkIndex, String fileName,
                            String titlePath, String rawText) {
    }

    private record QuestionRun(GoldQuestion question, Set<Long> goldChunkIds, List<VectorMatch> matches) {
    }
}
