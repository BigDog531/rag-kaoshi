package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.KnowledgeBaseService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识库接口：只返回当前用户自己的知识库；
 * 写操作的授权由登录态负责，不再需要共享写入口令。
 */
@RestController
@RequestMapping("/api/knowledge-bases")
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;

    public KnowledgeBaseController(KnowledgeBaseService knowledgeBaseService) {
        this.knowledgeBaseService = knowledgeBaseService;
    }

    @GetMapping
    public List<KnowledgeBaseResponse> list(@CurrentUser AuthUser user) {
        return knowledgeBaseService.listAll(user.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public KnowledgeBaseResponse create(@CurrentUser AuthUser user,
                                        @RequestBody CreateKnowledgeBaseRequest request) {
        return knowledgeBaseService.create(user.id(), request);
    }

    @PutMapping("/{kbId}")
    public KnowledgeBaseResponse update(@CurrentUser AuthUser user,
                                        @PathVariable Long kbId,
                                        @RequestBody UpdateKnowledgeBaseRequest request) {
        return knowledgeBaseService.update(user.id(), kbId, request);
    }

    /** 删除知识库：文档、分块、会话历史与上传文件都会一起删除，不可恢复。 */
    @DeleteMapping("/{kbId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@CurrentUser AuthUser user, @PathVariable Long kbId) {
        knowledgeBaseService.delete(user.id(), kbId);
    }
}
