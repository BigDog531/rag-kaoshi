package com.kaoyan.ragqa.service.retrieval;

import com.kaoyan.ragqa.repository.ChunkVectorRepository.NeighborRange;
import com.kaoyan.ragqa.repository.ChunkVectorRepository.VectorMatch;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 相邻块扩展的纯函数实现：算区间 → 合并 → 去重 → 裁剪 → 排序。
 * 不碰数据库也不碰 Spring，便于单测覆盖边界。
 *
 * 最终列表按 (文档, 块序号) 升序，让同一文档的连续块挨在一起：
 * 模型读到的是一段连贯原文，而不是按相似度打散的碎片。
 * 编号顺序就是这个顺序，因此 citations 的先后也随之为文档顺序。
 */
public final class ChunkExpansion {

    private ChunkExpansion() {
    }

    private record Span(int from, int to) {
    }

    /** 从命中块（已按相似度降序）生成邻居查询区间；同文档重叠区间合并，避免重复扫描。 */
    public static List<NeighborRange> ranges(List<VectorMatch> hits, int expandTopN, int radius) {
        if (hits == null || hits.isEmpty() || expandTopN <= 0 || radius <= 0) {
            return List.of();
        }
        int limit = Math.min(expandTopN, hits.size());

        Map<Long, List<Span>> byDocument = new LinkedHashMap<>();
        for (int i = 0; i < limit; i++) {
            VectorMatch hit = hits.get(i);
            byDocument.computeIfAbsent(hit.documentId(), key -> new ArrayList<>())
                    .add(new Span(Math.max(0, hit.chunkIndex() - radius), hit.chunkIndex() + radius));
        }

        List<NeighborRange> merged = new ArrayList<>(byDocument.size());
        for (Map.Entry<Long, List<Span>> entry : byDocument.entrySet()) {
            List<Span> spans = entry.getValue().stream()
                    .sorted(Comparator.comparingInt(Span::from))
                    .toList();
            int from = spans.get(0).from();
            int to = spans.get(0).to();
            for (int i = 1; i < spans.size(); i++) {
                Span next = spans.get(i);
                if (next.from() <= to + 1) {
                    to = Math.max(to, next.to());
                }
                else {
                    merged.add(new NeighborRange(entry.getKey(), from, to));
                    from = next.from();
                    to = next.to();
                }
            }
            merged.add(new NeighborRange(entry.getKey(), from, to));
        }
        return List.copyOf(merged);
    }

    /**
     * 合并命中块与邻居，输出最终上下文列表。
     *
     * @param hits      命中块，已按相似度降序且都过了阈值
     * @param neighbors 数据库查回的邻居候选（可能包含命中块自身）
     * @param maxChunks 最终块数上限；命中块（距离 0）必留，超出的邻居先丢远的
     */
    public static List<VectorMatch> merge(List<VectorMatch> hits, List<VectorMatch> neighbors,
                                          int maxChunks) {
        if (hits == null || hits.isEmpty()) {
            return List.of();
        }
        Map<Long, VectorMatch> merged = new LinkedHashMap<>();
        Map<Long, Integer> distance = new HashMap<>();
        for (VectorMatch hit : hits) {
            merged.putIfAbsent(hit.chunkId(), hit);
            distance.putIfAbsent(hit.chunkId(), 0);
        }
        if (neighbors != null) {
            for (VectorMatch neighbor : neighbors) {
                if (merged.containsKey(neighbor.chunkId())) {
                    continue;
                }
                merged.put(neighbor.chunkId(), neighbor);
                distance.put(neighbor.chunkId(), minDistance(neighbor, hits));
            }
        }
        return merged.values().stream()
                .sorted(Comparator.comparingInt((VectorMatch match) -> distance.get(match.chunkId()))
                        .thenComparing(Comparator.comparingDouble(VectorMatch::score).reversed()))
                .limit(maxChunks)
                .sorted(Comparator.comparing(VectorMatch::documentId)
                        .thenComparingInt(VectorMatch::chunkIndex))
                .toList();
    }

    /** 邻居块到最近命中块的距离（按块序号差，只算同一文档内）。 */
    private static int minDistance(VectorMatch neighbor, List<VectorMatch> hits) {
        int best = Integer.MAX_VALUE;
        for (VectorMatch hit : hits) {
            if (hit.documentId().equals(neighbor.documentId())) {
                best = Math.min(best, Math.abs(hit.chunkIndex() - neighbor.chunkIndex()));
            }
        }
        return best;
    }
}
