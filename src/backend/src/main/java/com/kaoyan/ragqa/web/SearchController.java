package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.retrieval.VectorSearchService;
import com.kaoyan.ragqa.web.dto.SearchRequest;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 最小检索接口：问题 → Top-K 片段，不做大模型生成（F7 再拼 Prompt）。
 * 空数组表示没有超过相似度阈值的结果。
 */
@RestController
@RequestMapping("/api/knowledge-bases/{kbId}")
public class SearchController {

    private final VectorSearchService vectorSearchService;

    public SearchController(VectorSearchService vectorSearchService) {
        this.vectorSearchService = vectorSearchService;
    }

    @PostMapping("/search")
    public List<SearchResultResponse> search(@PathVariable Long kbId,
                                             @RequestBody SearchRequest request) {
        return vectorSearchService.search(kbId, request.query(), request.topK());
    }
}
