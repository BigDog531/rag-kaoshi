package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.KnowledgeBaseService;
import com.kaoyan.ragqa.web.dto.CreateKnowledgeBaseRequest;
import com.kaoyan.ragqa.web.dto.KnowledgeBaseResponse;
import com.kaoyan.ragqa.web.dto.UpdateKnowledgeBaseRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识库接口：列表（各页通用）+ 新建 / 修改 / 删除（F8 多库管理）。
 * 三个写操作都需要 X-Upload-Token（未配置口令时放行）。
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

    @PutMapping("/{kbId}")
    public KnowledgeBaseResponse update(@PathVariable Long kbId,
                                        @RequestBody UpdateKnowledgeBaseRequest request,
                                        @RequestHeader(value = UploadTokenGuard.HEADER,
                                                required = false) String token) {
        uploadTokenGuard.require(token);
        return knowledgeBaseService.update(kbId, request);
    }

    /** 删除知识库：文档、分块、会话历史与上传文件都会一起删除，不可恢复。 */
    @DeleteMapping("/{kbId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long kbId,
                       @RequestHeader(value = UploadTokenGuard.HEADER,
                               required = false) String token) {
        uploadTokenGuard.require(token);
        knowledgeBaseService.delete(kbId);
    }
}
