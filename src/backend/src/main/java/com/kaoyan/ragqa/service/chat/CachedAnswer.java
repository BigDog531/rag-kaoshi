package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.web.dto.CitationResponse;

import java.util.List;

/**
 * 一次缓存命中：答案、引用、是否命中资料，以及命中的缓存行 id（用于 hit_count）。
 * exact=true 表示精确哈希命中；false 表示语义相似命中（score 为实际余弦相似度）。
 */
public record CachedAnswer(
        Long cacheId,
        String answer,
        List<CitationResponse> citations,
        boolean grounded,
        double score,
        boolean exact) {

    public CachedAnswer {
        citations = citations == null ? List.of() : List.copyOf(citations);
    }
}
