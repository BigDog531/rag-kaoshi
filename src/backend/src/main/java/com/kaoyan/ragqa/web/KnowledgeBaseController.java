package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.KnowledgeBaseService;
import com.kaoyan.ragqa.web.dto.CreateKnowledgeBaseRequest;
import com.kaoyan.ragqa.web.dto.KnowledgeBaseResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识库接口：列表（各页通用）+ 新建（F8 多库管理）。
 * 新建属于写操作，需要 X-Upload-Token（未配置口令时放行）。
 */
@RestController
@RequestMapping("/api/knowledge-bases")
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;
    private final UploadTokenGuard uploadTokenGuard;

    public KnowledgeBaseController(KnowledgeBaseService knowledgeBaseService,
                                   UploadTokenGuard uploadTokenGuard) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.uploadTokenGuard = uploadTokenGuard;
    }

    @GetMapping
    public List<KnowledgeBaseResponse> list() {
        return knowledgeBaseService.listAll();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public KnowledgeBaseResponse create(@RequestBody CreateKnowledgeBaseRequest request,
                                        @RequestHeader(value = UploadTokenGuard.HEADER,
                                                required = false) String token) {
        uploadTokenGuard.require(token);
        return knowledgeBaseService.create(request);
    }
}
