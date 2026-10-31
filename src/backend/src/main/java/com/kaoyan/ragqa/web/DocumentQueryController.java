package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.DocumentQueryService;
import com.kaoyan.ragqa.web.dto.DocumentListItemResponse;
import com.kaoyan.ragqa.web.dto.DocumentStatusResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 文档状态与生命周期接口：查询、列表、重解析、删除。
 * 上传接口仍在 DocumentController，职责不混在一起。
 * 重解析/删除属于写操作，需要 X-Upload-Token（未配置口令时放行）。
 */
@RestController
@RequestMapping("/api")
public class DocumentQueryController {

    private final DocumentQueryService documentQueryService;
    private final UploadTokenGuard uploadTokenGuard;

    public DocumentQueryController(DocumentQueryService documentQueryService,
                                   UploadTokenGuard uploadTokenGuard) {
        this.documentQueryService = documentQueryService;
        this.uploadTokenGuard = uploadTokenGuard;
    }

    @GetMapping("/documents/{id}")
    public DocumentStatusResponse status(@PathVariable Long id) {
        return documentQueryService.getStatus(id);
    }

    @GetMapping("/knowledge-bases/{kbId}/documents")
    public List<DocumentListItemResponse> list(@PathVariable Long kbId) {
        return documentQueryService.list(kbId);
    }

    @PostMapping("/documents/{id}/reparse")
    public ResponseEntity<Void> reparse(
            @PathVariable Long id,
            @RequestHeader(value = UploadTokenGuard.HEADER, required = false) String token) {
        uploadTokenGuard.require(token);
        documentQueryService.reparse(id);
        return ResponseEntity.accepted().build();
    }

    @DeleteMapping("/documents/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable Long id,
            @RequestHeader(value = UploadTokenGuard.HEADER, required = false) String token) {
        uploadTokenGuard.require(token);
        documentQueryService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
