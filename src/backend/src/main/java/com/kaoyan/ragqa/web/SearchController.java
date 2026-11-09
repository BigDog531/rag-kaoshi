package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.KnowledgeBaseAccessService;
import com.kaoyan.ragqa.service.retrieval.VectorSearchService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.SearchRequest;
import com.kaoyan.ragqa.web.dto.SearchResultResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 最小检索接口：问题 → Top-K 片段，不做大模型生成。
 * 空数组表示没有超过相似度阈值的结果。
 * 检索前必须校验知识库归属，否则改个 kbId 就能看别人的资料。
 */
@RestController
@RequestMapping("/api/knowledge-bases/{kbId}")
public class SearchController {

    private final VectorSearchService vectorSearchService;
    private final KnowledgeBaseAccessService accessService;

    public SearchController(VectorSearchService vectorSearchService,
                            KnowledgeBaseAccessService accessService) {
        this.vectorSearchService = vectorSearchService;
        this.accessService = accessService;
    }

    @PostMapping("/search")
    public List<SearchResultResponse> search(@CurrentUser AuthUser user,
                                             @PathVariable Long kbId,
                                             @RequestBody SearchRequest request) {
        accessService.requireOwnedKbExists(kbId, user.id());
        return vectorSearchService.search(kbId, request.query(), request.topK());
    }
}
