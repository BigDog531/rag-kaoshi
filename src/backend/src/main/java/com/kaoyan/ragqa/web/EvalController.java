package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.eval.EvalService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.EvalDatasetRequest;
import com.kaoyan.ragqa.web.dto.EvalDatasetResponse;
import com.kaoyan.ragqa.web.dto.EvalResultResponse;
import com.kaoyan.ragqa.web.dto.EvalRunRequest;
import com.kaoyan.ragqa.web.dto.EvalRunResponse;
import com.kaoyan.ragqa.web.dto.EvalScoreRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
import java.nio.charset.StandardCharsets;
import java.util.List;

/** 评测：数据集、同题多模型运行、人工打分与 CSV 导出。全部按当前用户隔离。 */
@RestController
@RequestMapping("/api/eval")
public class EvalController {

    private final EvalService evalService;

    public EvalController(EvalService evalService) {
        this.evalService = evalService;
    }

    @PostMapping("/datasets")
    @ResponseStatus(HttpStatus.CREATED)
    public EvalDatasetResponse createDataset(@CurrentUser AuthUser user,
                                             @RequestBody EvalDatasetRequest request) {
        return evalService.createDataset(user.id(), request);
    }

    @GetMapping("/datasets")
    public List<EvalDatasetResponse> listDatasets(@CurrentUser AuthUser user) {
        return evalService.listDatasets(user.id());
    }

    /** CSV 导入：列顺序「问题,参考答案,章节」，表头可选；name 为空时用文件名。 */
    @PostMapping("/datasets/import")
    @ResponseStatus(HttpStatus.CREATED)
    public EvalDatasetResponse importCsv(@CurrentUser AuthUser user,
                                         @RequestParam("file") MultipartFile file,
                                         @RequestParam("knowledgeBaseId") Long knowledgeBaseId,
                                         @RequestParam(value = "name", required = false) String name) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要导入的 CSV 文件");
        }
        if (file.getSize() > 2 * 1024 * 1024) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "CSV 文件不能超过 2MB");
        }
        byte[] content;
        try {
            content = file.getBytes();
        }
        catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "读取上传文件失败，请重试");
        }
        return evalService.importCsv(user.id(), knowledgeBaseId, name,
                file.getOriginalFilename(), content);
    }

    @PostMapping("/runs")
    @ResponseStatus(HttpStatus.CREATED)
    public EvalRunResponse startRun(@CurrentUser AuthUser user,
                                    @RequestBody EvalRunRequest request) {
        return evalService.startRun(user.id(), request);
    }

    @GetMapping("/runs")
    public List<EvalRunResponse> listRuns(@CurrentUser AuthUser user,
                                          @RequestParam(required = false) Integer limit) {
        return evalService.listRuns(user.id(), limit);
    }

    @GetMapping("/runs/{id}")
    public EvalRunResponse getRun(@CurrentUser AuthUser user, @PathVariable Long id) {
        return evalService.getRun(user.id(), id);
    }

    @GetMapping("/runs/{id}/results")
    public List<EvalResultResponse> listResults(@CurrentUser AuthUser user, @PathVariable Long id) {
        return evalService.listResults(user.id(), id);
    }

    /** 触发 LLM 自动评分；异步执行，前端轮询 run.autoScoreStatus 判断结束。 */
    @PostMapping("/runs/{id}/auto-score")
    public EvalRunResponse autoScore(@CurrentUser AuthUser user, @PathVariable Long id) {
        return evalService.autoScore(user.id(), id);
    }

    @PutMapping("/results/{id}/score")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void score(@CurrentUser AuthUser user,
                      @PathVariable Long id,
                      @RequestBody EvalScoreRequest request) {
        evalService.score(user.id(), id, request);
    }

    @GetMapping("/runs/{id}/export")
    public ResponseEntity<byte[]> export(@CurrentUser AuthUser user, @PathVariable Long id) {
        byte[] body = evalService.exportCsv(user.id(), id);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"eval-run-" + id + ".csv\"")
                .body(body);
    }
}
