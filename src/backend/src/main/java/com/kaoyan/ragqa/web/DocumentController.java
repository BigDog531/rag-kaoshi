package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.service.DocumentStorageService;
import com.kaoyan.ragqa.web.dto.DocumentUploadResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 文档上传接口：multipart/form-data，一个 file 表单字段。
 * 新建文档返回 201；命中同库重复内容返回 200 + 已有文档信息。
 * 上传属于写操作，需要 X-Upload-Token（未配置口令时放行）。
 */
@RestController
@RequestMapping("/api/knowledge-bases/{kbId}/documents")
public class DocumentController {

    private final DocumentStorageService documentStorageService;
    private final UploadTokenGuard uploadTokenGuard;

    public DocumentController(DocumentStorageService documentStorageService,
                              UploadTokenGuard uploadTokenGuard) {
        this.documentStorageService = documentStorageService;
        this.uploadTokenGuard = uploadTokenGuard;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DocumentUploadResponse> upload(
            @PathVariable Long kbId,
            @RequestParam("file") MultipartFile file,
            @RequestHeader(value = UploadTokenGuard.HEADER, required = false) String token) {
        uploadTokenGuard.require(token);
        DocumentStorageService.StoreResult result = documentStorageService.store(kbId, file);
        Document document = result.document();
        DocumentUploadResponse body = new DocumentUploadResponse(
                document.getId(), document.getFileName(), document.getStatus(),
                file.getSize(), result.duplicate());
        HttpStatus status = result.duplicate() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(body);
    }
}
