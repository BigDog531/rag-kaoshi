package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.DocumentStorageService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.DocumentUploadResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 文档上传接口：multipart/form-data，一个 file 表单字段。
 * 新建文档返回 201；命中同库重复内容返回 200 + 已有文档信息。
 * 只能上传到当前用户自己的知识库。
 */
@RestController
@RequestMapping("/api/knowledge-bases/{kbId}/documents")
public class DocumentController {

    private final DocumentStorageService documentStorageService;

    public DocumentController(DocumentStorageService documentStorageService) {
        this.documentStorageService = documentStorageService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DocumentUploadResponse> upload(
            @CurrentUser AuthUser user,
            @PathVariable Long kbId,
            @RequestParam("file") MultipartFile file) {
        DocumentStorageService.StoreResult result =
                documentStorageService.store(kbId, user.id(), file);
        DocumentUploadResponse body = new DocumentUploadResponse(
                result.documentId(), result.fileName(), result.status(),
                file.getSize(), result.duplicate());
        HttpStatus status = result.duplicate() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(body);
    }
}
