package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.exampoint.ExamPointService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.ExamPointImportResponse;
import com.kaoyan.ragqa.web.dto.ExamPointRequest;
import com.kaoyan.ragqa.web.dto.ExamPointResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;

/** 考点重要度（D45）：单条增改删 + CSV 批量导入 + 按库查看。全部按当前用户与知识库隔离。 */
@RestController
@RequestMapping("/api/exam-points")
public class ExamPointController {

    private static final long MAX_CSV_BYTES = 1024 * 1024;

    private final ExamPointService examPointService;

    public ExamPointController(ExamPointService examPointService) {
        this.examPointService = examPointService;
    }

    @GetMapping
    public List<ExamPointResponse> list(@CurrentUser AuthUser user,
                                        @RequestParam Long knowledgeBaseId) {
        return examPointService.list(user.id(), knowledgeBaseId);
    }

    /** CSV 列顺序「章节路径,考点,重要度,题型」，表头可选；重复考点按章节+考点名覆盖更新。 */
    @PostMapping("/import")
    public ExamPointImportResponse importCsv(@CurrentUser AuthUser user,
                                             @RequestParam Long knowledgeBaseId,
                                             @RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要导入的 CSV 文件");
        }
        if (file.getSize() > MAX_CSV_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "考点 CSV 不能超过 1MB");
        }
        byte[] content;
        try {
            content = file.getBytes();
        }
        catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "读取上传文件失败，请重试");
        }
        return examPointService.importCsv(user.id(), knowledgeBaseId, content);
    }

    /** 单条新增考点；同一章节同名考点已存在返回 409。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ExamPointResponse create(@CurrentUser AuthUser user,
                                    @RequestBody(required = false) ExamPointRequest request) {
        return examPointService.create(user.id(), request);
    }

    /** 单条编辑考点；不改知识库归属，越权或不存在返回 404。 */
    @PutMapping("/{id}")
    public ExamPointResponse update(@CurrentUser AuthUser user,
                                    @PathVariable Long id,
                                    @RequestBody(required = false) ExamPointRequest request) {
        return examPointService.update(user.id(), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@CurrentUser AuthUser user, @PathVariable Long id) {
        examPointService.delete(user.id(), id);
    }

    @DeleteMapping
    public int deleteAll(@CurrentUser AuthUser user, @RequestParam Long knowledgeBaseId) {
        return examPointService.deleteAll(user.id(), knowledgeBaseId);
    }
}
