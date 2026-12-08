package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.repository.ChunkVectorRepository.VectorMatch;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 召回实验口径的纯单测：不启动 Spring、不加载 ONNX、不连数据库。
 * 目的不是证明某个阈值「对」，而是钉住计算方式，防止实验脚本和审计服务口径漂移。
 */
class RetrievalTuningMetricsTest {

    @Test
    void firstHitRankReturnsOneBasedRank() {
        List<VectorMatch> matches = List.of(
                match(1L, 0.90),
                match(2L, 0.80),
                match(3L, 0.70));

        assertThat(RetrievalTuningMetrics.firstHitRank(matches, Set.of(1L))).isEqualTo(1);
        assertThat(RetrievalTuningMetrics.firstHitRank(matches, Set.of(3L))).isEqualTo(3);
    }

    @Test
    void firstHitRankFindsTheEighthBlock() {
        List<VectorMatch> matches = new ArrayList<>();
        for (long chunkId = 1; chunkId <= 8; chunkId++) {
            matches.add(match(chunkId, 1.0 - chunkId * 0.01));
        }

        assertThat(RetrievalTuningMetrics.firstHitRank(matches, Set.of(8L))).isEqualTo(8);
    }

    @Test
    void firstHitRankReturnsZeroWhenNoGoldOrEmpty() {
        List<VectorMatch> matches = List.of(match(1L, 0.90), match(2L, 0.80));

        assertThat(RetrievalTuningMetrics.firstHitRank(matches, Set.of(99L))).isZero();
        assertThat(RetrievalTuningMetrics.firstHitRank(List.of(), Set.of(1L))).isZero();
        assertThat(RetrievalTuningMetrics.firstHitRank(matches, Set.of())).isZero();
    }

    @Test
    void recallAtCountsAllHits() {
        assertThat(RetrievalTuningMetrics.recallAt(List.of(1, 2, 3), 3)).isEqualTo(1.0);
    }

    @Test
    void recallAtUsesResolvableQuestionCountAsDenominator() {
        assertThat(RetrievalTuningMetrics.recallAt(List.of(1, 5, 12), 3))
                .isCloseTo(1.0 / 3, within(1e-9));
        assertThat(RetrievalTuningMetrics.recallAt(List.of(1, 5, 12), 8))
                .isCloseTo(2.0 / 3, within(1e-9));
        assertThat(RetrievalTuningMetrics.recallAt(List.of(1, 5, 8), 8))
                .isEqualTo(1.0);
    }

    @Test
    void recallAtKeepsUnhitQuestionsInDenominator() {
        assertThat(RetrievalTuningMetrics.recallAt(List.of(1, 0), 8)).isEqualTo(0.5);
        assertThat(RetrievalTuningMetrics.recallAt(List.of(0), 8)).isZero();
    }

    @Test
    void recallAtEmptyRanksIsZero() {
        assertThat(RetrievalTuningMetrics.recallAt(List.of(), 8)).isZero();
    }

    @Test
    void bigramCoverageIsZeroForUnrelatedText() {
        assertThat(RetrievalTuningMetrics.bigramCoverage("网络层", "传输层")).isZero();
    }

    @Test
    void bigramCoverageCountsOverlap() {
        // 查询 4 个二元组（网络/络层/层协/协议），标题命中 2 个（网络/络层）。
        assertThat(RetrievalTuningMetrics.bigramCoverage("网络层协议", "4.4 网络层"))
                .isCloseTo(0.5, within(1e-9));
    }

    @Test
    void bigramCoverageNormalizesFullWidthAndCase() {
        assertThat(RetrievalTuningMetrics.bigramCoverage("ＡＲＰ", "ARP 协议")).isEqualTo(1.0);
    }

    @Test
    void bigramCoverageIsZeroForBlankQuery() {
        assertThat(RetrievalTuningMetrics.bigramCoverage("", "网络层")).isZero();
        assertThat(RetrievalTuningMetrics.bigramCoverage("   ", "网络层")).isZero();
    }

    @Test
    void bigramCoverageUsesSingleCharTokenWhenLengthIsOne() {
        assertThat(RetrievalTuningMetrics.bigramCoverage("网", "网")).isEqualTo(1.0);
    }

    @Test
    void rerankWithZeroAlphaKeepsOriginalOrder() {
        List<VectorMatch> matches = List.of(
                match(1L, 0.90, "无关标题\n正文"),
                match(2L, 0.50, "网络层协议\n正文"));

        List<VectorMatch> reranked = RetrievalTuningMetrics.rerankWithTitleBoost(matches, "网络层协议", 0);

        assertThat(reranked).extracting(VectorMatch::chunkId).containsExactly(1L, 2L);
        assertThat(reranked).isNotSameAs(matches);
    }

    @Test
    void rerankPromotesLowScoreBlockWithHighTitleOverlap() {
        List<VectorMatch> matches = List.of(
                match(1L, 0.60, "无关标题\n正文"),
                match(2L, 0.58, "网络层协议\n正文"));

        List<VectorMatch> reranked = RetrievalTuningMetrics.rerankWithTitleBoost(matches, "网络层协议", 0.05);

        assertThat(reranked).extracting(VectorMatch::chunkId).containsExactly(2L, 1L);
        // 原列表不能被原地修改，避免调用方后续统计拿到被重排过的顺序。
        assertThat(matches).extracting(VectorMatch::chunkId).containsExactly(1L, 2L);
    }

    @Test
    void rerankKeepsOrderWhenNoTitleOverlap() {
        List<VectorMatch> matches = List.of(
                match(1L, 0.90, "无关标题甲\n正文"),
                match(2L, 0.50, "无关标题乙\n正文"));

        List<VectorMatch> reranked = RetrievalTuningMetrics.rerankWithTitleBoost(matches, "网络层协议", 0.05);

        assertThat(reranked).extracting(VectorMatch::chunkId).containsExactly(1L, 2L);
    }

    @Test
    void correctFirstHitRetainedIncludesThresholdBoundary() {
        List<VectorMatch> matches = List.of(match(1L, 0.40));

        assertThat(RetrievalTuningMetrics.correctFirstHitRetained(matches, Set.of(1L), 0.40)).isTrue();
        assertThat(RetrievalTuningMetrics.correctFirstHitRetained(matches, Set.of(1L), 0.4001)).isFalse();
    }

    @Test
    void correctFirstHitRetainedUsesTheFirstGoldBlock() {
        List<VectorMatch> matches = List.of(
                match(2L, 0.90),
                match(1L, 0.45));

        assertThat(RetrievalTuningMetrics.correctFirstHitRetained(matches, Set.of(1L), 0.50)).isFalse();
        assertThat(RetrievalTuningMetrics.correctFirstHitRetained(matches, Set.of(1L), 0.45)).isTrue();
    }

    @Test
    void correctFirstHitRetainedIsFalseWithoutGoldBlock() {
        List<VectorMatch> matches = List.of(match(1L, 0.90));

        assertThat(RetrievalTuningMetrics.correctFirstHitRetained(matches, Set.of(99L), 0.30)).isFalse();
    }

    @Test
    void nonGoldAboveThresholdOnlyCountsTopK() {
        List<VectorMatch> matches = List.of(
                match(1L, 0.90),
                match(2L, 0.50),
                match(3L, 0.45));

        // topK=2 时第 3 条不参与统计。
        assertThat(RetrievalTuningMetrics.nonGoldAboveThreshold(matches, Set.of(1L), 0.45, 2)).isEqualTo(1);
        assertThat(RetrievalTuningMetrics.nonGoldAboveThreshold(matches, Set.of(1L), 0.45, 3)).isEqualTo(2);
    }

    @Test
    void nonGoldAboveThresholdExcludesGoldAndHonorsBoundary() {
        List<VectorMatch> matches = List.of(
                match(1L, 0.90),
                match(2L, 0.50),
                match(3L, 0.45));

        assertThat(RetrievalTuningMetrics.nonGoldAboveThreshold(matches, Set.of(1L), 0.50, 8)).isEqualTo(1);
        assertThat(RetrievalTuningMetrics.nonGoldAboveThreshold(matches, Set.of(1L), 0.5001, 8)).isZero();
        assertThat(RetrievalTuningMetrics.nonGoldAboveThreshold(matches, Set.of(1L), 0.45, 0)).isZero();
    }

    private static VectorMatch match(long chunkId, double score) {
        return new VectorMatch(chunkId, 1L, 0, "f.md", "标题\n正文", score);
    }

    private static VectorMatch match(long chunkId, double score, String text) {
        return new VectorMatch(chunkId, 1L, 0, "f.md", text, score);
    }
}
