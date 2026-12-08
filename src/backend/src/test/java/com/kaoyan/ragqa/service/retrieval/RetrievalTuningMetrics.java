package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.repository.ChunkVectorRepository.VectorMatch;
import com.kaoyan.ragqa.service.quiz.QuizTextNormalizer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 召回参数实验的纯计算口径：不依赖 Spring、不连数据库、不加载模型，
 * 这样阈值 / topK / 标题加权的取舍可以先用普通单测钉住，再拿真实数据跑实验。
 *
 * 所有口径都刻意与 {@link RetrievalAuditService} 保持一致：
 * 首命中名次按 1 起算，0 表示「可解析但没命中」；recall 分母只放可解析题。
 */
public final class RetrievalTuningMetrics {

    private RetrievalTuningMetrics() {
    }

    /**
     * 首个命中金标块的名次（1 起算）。
     *
     * 入参 matches 必须是检索原始顺序（分数降序）；返回 0 表示前 limit 条里没有金标块，
     * 也用于空列表。不能用名次 0 表示「未命中」以外的含义，避免把空结果和未命中混在一起。
     */
    public static int firstHitRank(List<VectorMatch> matches, Set<Long> goldChunkIds) {
        if (matches == null || matches.isEmpty() || goldChunkIds == null || goldChunkIds.isEmpty()) {
            return 0;
        }
        for (int index = 0; index < matches.size(); index++) {
            if (goldChunkIds.contains(matches.get(index).chunkId())) {
                return index + 1;
            }
        }
        return 0;
    }

    /**
     * recall@K：ranks 只传「可解析题」的首命中名次（0 表示可解析但未命中）。
     *
     * 分母是 ranks.size()，不额外过滤 0；这样「未命中」会如实拉低召回率，
     * 而不是从分母里消失制造虚高数字。空集合返回 0，由调用方决定是否视为不适用。
     */
    public static double recallAt(Collection<Integer> ranks, int k) {
        if (ranks == null || ranks.isEmpty()) {
            return 0;
        }
        long hits = ranks.stream().filter(rank -> rank != null && rank > 0 && rank <= k).count();
        return (double) hits / ranks.size();
    }

    /**
     * 查询与标题路径的字符二元组覆盖率。
     *
     * 先做 QuizTextNormalizer.normalize（NFKC + 去空白标点 + 小写），再按 Java char 切二元组：
     * 中文不需要分词，char 二元组足以衡量「标题里出现了多少查询片段」。
     * 归一化后长度为 1 时退化为单字符 token；长度为 0 直接返回 0。
     * 分母固定为查询自己的二元组数，所以结果落在 [0,1]，不会因为标题很长而虚高。
     */
    public static double bigramCoverage(String query, String titlePath) {
        String normalizedQuery = QuizTextNormalizer.normalize(query);
        if (normalizedQuery.isEmpty()) {
            return 0;
        }
        Set<String> queryTokens = charBigrams(normalizedQuery);
        if (queryTokens.isEmpty()) {
            return 0;
        }
        int total = queryTokens.size();
        queryTokens.retainAll(charBigrams(QuizTextNormalizer.normalize(titlePath)));
        return (double) queryTokens.size() / total;
    }

    /**
     * 标题加权重排：boosted = 原始余弦分 + alpha × 标题二元组覆盖率。
     *
     * 标题路径取 chunk.text 的第一行（入库时写入的标题路径）。
     * 用 List.sort（TimSort，稳定排序）按 boosted 降序：同分时保持原顺序，
     * 因此 alpha=0 且输入本身是分数降序时输出顺序完全不变。
     * 返回新列表，不修改调用方传入的列表。
     */
    public static List<VectorMatch> rerankWithTitleBoost(List<VectorMatch> matches, String query, double alpha) {
        List<VectorMatch> reranked = new ArrayList<>(matches);
        reranked.sort(Comparator.comparingDouble(
                        (VectorMatch match) -> match.score() + alpha * bigramCoverage(query, firstLine(match.text())))
                .reversed());
        return reranked;
    }

    /**
     * 阈值过滤后首个正确块是否仍被保留：找到第一个金标块，判断它的分数是否 >= threshold。
     *
     * 边界取「大于等于」：阈值过滤通常写成 score >= threshold，恰好等于阈值必须算保留。
     * 没有任何金标块（未命中）返回 false，不能把「没找到」当成「分数够」。
     */
    public static boolean correctFirstHitRetained(List<VectorMatch> matches, Set<Long> goldChunkIds,
                                                  double threshold) {
        for (VectorMatch match : matches) {
            if (goldChunkIds.contains(match.chunkId())) {
                return match.score() >= threshold;
            }
        }
        return false;
    }

    /**
     * top-K 内「非金标但分数达到阈值」的块数：用来估计阈值过滤后还会漏进多少噪声。
     *
     * 只统计前 topK 条；金标块不计入；阈值同样取 >=。
     * topK 大于实际结果数时按实际条数算，topK <= 0 返回 0。
     */
    public static int nonGoldAboveThreshold(List<VectorMatch> matches, Set<Long> goldChunkIds,
                                            double threshold, int topK) {
        if (matches == null || matches.isEmpty() || topK <= 0) {
            return 0;
        }
        int limit = Math.min(topK, matches.size());
        int count = 0;
        for (int index = 0; index < limit; index++) {
            VectorMatch match = matches.get(index);
            if (!goldChunkIds.contains(match.chunkId()) && match.score() >= threshold) {
                count++;
            }
        }
        return count;
    }

    /** 标题路径 = raw_text 的第一行；没有换行时整段就是标题，统一 trim。 */
    static String firstLine(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        int newline = text.indexOf('\n');
        return (newline < 0 ? text : text.substring(0, newline)).trim();
    }

    private static Set<String> charBigrams(String normalized) {
        Set<String> tokens = new LinkedHashSet<>();
        if (normalized.length() == 1) {
            tokens.add(normalized);
        }
        else {
            for (int index = 0; index + 1 < normalized.length(); index++) {
                tokens.add(normalized.substring(index, index + 2));
            }
        }
        return tokens;
    }
}
