package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.DocumentQueryService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.DocumentListItemResponse;
import com.kaoyan.ragqa.web.dto.DocumentStatusResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 文档状态与生命周期接口：查询、列表、重解析、删除。
 * 上传接口仍在 DocumentController，职责不混在一起。
 * 所有操作只能作用于当前用户自己的知识库/文档。
 */
@RestController
@RequestMapping("/api")
public class DocumentQueryController {

    private final DocumentQueryService documentQueryService;

    public DocumentQueryController(DocumentQueryService documentQueryService) {
        this.documentQueryService = documentQueryService;
    }

    @GetMapping("/documents/{id}")
    public DocumentStatusResponse status(@CurrentUser AuthUser user, @PathVariable Long id) {
        return documentQueryService.getStatus(id, user.id());
    }

    @GetMapping("/knowledge-bases/{kbId}/documents")
    public List<DocumentListItemResponse> list(@CurrentUser AuthUser user,
                                               @PathVariable Long kbId) {
        return documentQueryService.list(kbId, user.id());
    }

    @PostMapping("/documents/{id}/reparse")
    public ResponseEntity<Void> reparse(@CurrentUser AuthUser user, @PathVariable Long id) {
        documentQueryService.reparse(id, user.id());
        return ResponseEntity.accepted().build();
    }

    @DeleteMapping("/documents/{id}")
    public ResponseEntity<Void> delete(@CurrentUser AuthUser user, @PathVariable Long id) {
        documentQueryService.delete(id, user.id());
        return ResponseEntity.noContent().build();
    }
}
