package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.service.backup.KnowledgeBaseExportService;
import com.kaoyan.ragqa.service.backup.KnowledgeBaseImportService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.KnowledgeBaseImportResponse;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.nio.charset.StandardCharsets;

/**
 * 整库备份：导出/导入都只能操作当前用户自己的知识库。
 */
@RestController
@RequestMapping("/api/knowledge-bases/{kbId}")
public class KnowledgeBaseBackupController {

    private final KnowledgeBaseExportService exportService;
    private final KnowledgeBaseImportService importService;

    public KnowledgeBaseBackupController(KnowledgeBaseExportService exportService,
                                         KnowledgeBaseImportService importService) {
        this.exportService = exportService;
        this.importService = importService;
    }

    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(@CurrentUser AuthUser user,
                                                        @PathVariable Long kbId) {
        // 先确认库存在且属于当前用户，保证 404 在响应开始前返回，而不是下载到一半的坏 zip
        KnowledgeBase kb = exportService.requireKnowledgeBase(kbId, user.id());
        String fileName = exportService.suggestedFileName(kb);
        StreamingResponseBody body = out -> exportService.writeZip(kbId, user.id(), out);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(fileName, StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .body(body);
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public KnowledgeBaseImportResponse importZip(
            @CurrentUser AuthUser user,
            @PathVariable Long kbId,
            @RequestParam("file") MultipartFile file) {
        return importService.importZip(kbId, user.id(), file);
    }
}
