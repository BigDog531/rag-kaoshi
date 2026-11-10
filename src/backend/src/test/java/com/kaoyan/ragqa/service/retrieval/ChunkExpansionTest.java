package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.repository.ChunkVectorRepository.NeighborRange;
import com.kaoyan.ragqa.repository.ChunkVectorRepository.VectorMatch;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 相邻块扩展纯单元测试：不启动 Spring、不连数据库。 */
class ChunkExpansionTest {

    private static VectorMatch match(long chunkId, long documentId, int chunkIndex, double score) {
        return new VectorMatch(chunkId, documentId, chunkIndex, "408.md", "片段" + chunkId, score);
    }

    @Test
    void rangesCoverBeforeAndAfterSingleHit() {
        List<NeighborRange> ranges = ChunkExpansion.ranges(
                List.of(match(1, 10, 5, 0.9)), 3, 1);

        assertThat(ranges).containsExactly(new NeighborRange(10L, 4, 6));
    }

    @Test
    void rangesNeverGoNegative() {
        List<NeighborRange> ranges = ChunkExpansion.ranges(
                List.of(match(1, 10, 0, 0.9)), 3, 1);

        assertThat(ranges).containsExactly(new NeighborRange(10L, 0, 1));
    }

    @Test
    void rangesMergeOverlappingSpansInSameDocument() {
        List<NeighborRange> ranges = ChunkExpansion.ranges(
                List.of(match(1, 10, 5, 0.9), match(2, 10, 6, 0.8)), 3, 1);

        assertThat(ranges).containsExactly(new NeighborRange(10L, 4, 7));
    }

    @Test
    void rangesKeepDisjointSpansSeparate() {
        List<NeighborRange> ranges = ChunkExpansion.ranges(
                List.of(match(1, 10, 2, 0.9), match(2, 10, 10, 0.8)), 3, 1);

        assertThat(ranges).containsExactly(
                new NeighborRange(10L, 1, 3),
                new NeighborRange(10L, 9, 11));
    }

    @Test
    void rangesKeepDifferentDocumentsSeparate() {
        List<NeighborRange> ranges = ChunkExpansion.ranges(
                List.of(match(1, 10, 5, 0.9), match(2, 20, 5, 0.8)), 3, 1);

        assertThat(ranges).hasSize(2);
        assertThat(ranges).extracting(NeighborRange::documentId).containsExactlyInAnyOrder(10L, 20L);
    }

    @Test
    void rangesOnlyCoverTopN() {
        List<NeighborRange> ranges = ChunkExpansion.ranges(
                List.of(match(1, 10, 2, 0.9), match(2, 10, 20, 0.8), match(3, 10, 40, 0.7)), 2, 1);

        assertThat(ranges).containsExactly(
                new NeighborRange(10L, 1, 3),
                new NeighborRange(10L, 19, 21));
    }

    @Test
    void rangesEmptyWhenDisabled() {
        List<VectorMatch> hits = List.of(match(1, 10, 5, 0.9));

        assertThat(ChunkExpansion.ranges(hits, 3, 0)).isEmpty();
        assertThat(ChunkExpansion.ranges(hits, 0, 1)).isEmpty();
        assertThat(ChunkExpansion.ranges(List.of(), 3, 1)).isEmpty();
    }

    @Test
    void mergeDeduplicatesHitsAndNeighbors() {
        List<VectorMatch> hits = List.of(match(1, 10, 5, 0.9), match(2, 10, 6, 0.8));
        List<VectorMatch> neighbors = List.of(
                match(2, 10, 6, 0.3), match(3, 10, 4, 0.5), match(4, 10, 7, 0.4));

        List<VectorMatch> merged = ChunkExpansion.merge(hits, neighbors, 14);

        assertThat(merged).extracting(VectorMatch::chunkId).containsExactly(3L, 1L, 2L, 4L);
        // 命中块的分数不被邻居覆盖
        assertThat(merged).filteredOn(m -> m.chunkId() == 2L)
                .extracting(VectorMatch::score).containsExactly(0.8);
    }

    @Test
    void mergeSortsByDocumentThenChunkIndex() {
        List<VectorMatch> hits = List.of(match(9, 20, 3, 0.9), match(1, 10, 8, 0.85));

        List<VectorMatch> merged = ChunkExpansion.merge(hits, List.of(), 14);

        assertThat(merged).extracting(VectorMatch::chunkId).containsExactly(1L, 9L);
    }

    @Test
    void mergeDropsFarthestNeighborsWhenOverLimit() {
        // 命中在第 5 块：邻居 4、6 距离 1，邻居 3 距离 2
        List<VectorMatch> hits = List.of(match(50, 10, 5, 0.9));
        List<VectorMatch> neighbors = List.of(
                match(40, 10, 4, 0.5), match(60, 10, 6, 0.6), match(30, 10, 3, 0.7));

        List<VectorMatch> merged = ChunkExpansion.merge(hits, neighbors, 3);

        assertThat(merged).extracting(VectorMatch::chunkIndex).containsExactly(4, 5, 6);
    }

    @Test
    void mergeKeepsAllHitsWhenLimitEqualsHitCount() {
        List<VectorMatch> hits = List.of(match(1, 10, 5, 0.9), match(2, 10, 9, 0.8));

        List<VectorMatch> merged = ChunkExpansion.merge(hits, List.of(match(3, 10, 6, 0.7)), 2);

        assertThat(merged).extracting(VectorMatch::chunkId).containsExactly(1L, 2L);
    }

    @Test
    void mergeReturnsEmptyWithoutHits() {
        assertThat(ChunkExpansion.merge(List.of(), List.of(match(3, 10, 6, 0.7)), 14)).isEmpty();
    }
}
