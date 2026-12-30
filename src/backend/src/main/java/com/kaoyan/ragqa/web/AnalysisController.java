package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.analysis.AnalysisService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.AnalysisConfirmRequest;
import com.kaoyan.ragqa.web.dto.AnalysisConfirmResponse;
import com.kaoyan.ragqa.web.dto.AnalysisDetailResponse;
import com.kaoyan.ragqa.web.dto.AnalysisHistoryPageResponse;
import com.kaoyan.ragqa.web.dto.AnalysisRequest;
import com.kaoyan.ragqa.web.dto.AnalysisResponse;
import com.kaoyan.ragqa.web.dto.AnalysisSplitRequest;
import com.kaoyan.ragqa.web.dto.AnalysisSplitResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** F13 外部问答分析：拆分、同步分析、确认写薄弱点、最近分析历史。 */
@RestController
@RequestMapping("/api/analysis")
public class AnalysisController {

    private final AnalysisService analysisService;

    public AnalysisController(AnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    /** 规则拆三栏，不调模型；返回结果供前端展示并允许手动改。 */
    @PostMapping("/split")
    public AnalysisSplitResponse split(@CurrentUser AuthUser user,
                                       @RequestBody AnalysisSplitRequest request) {
        return analysisService.split(request == null ? null : request.text());
    }

    /** 同步分析：一次 LLM 调用，失败最多修复重试一次。 */
    @PostMapping
    public AnalysisResponse analyze(@CurrentUser AuthUser user,
                                    @RequestBody AnalysisRequest request) {
        return analysisService.analyze(user.id(), request);
    }

    /** 最近分析：分页 + 可选按知识库过滤。 */
    @GetMapping
    public AnalysisHistoryPageResponse list(@CurrentUser AuthUser user,
                                            @RequestParam(required = false) Long knowledgeBaseId,
                                            @RequestParam(required = false) Integer page,
                                            @RequestParam(required = false) Integer size) {
        return analysisService.listHistory(user.id(), knowledgeBaseId, page, size);
    }

    /** 单条分析详情：原始输入、分析结果、已确认薄弱点快照。 */
    @GetMapping("/{analysisId}")
    public AnalysisDetailResponse detail(@CurrentUser AuthUser user,
                                         @PathVariable Long analysisId) {
        return analysisService.detail(user.id(), analysisId);
    }

    /** 用户勾选确认后才写薄弱点；重复确认幂等。 */
    @PostMapping("/{analysisId}/confirm")
    public AnalysisConfirmResponse confirm(@CurrentUser AuthUser user,
                                           @PathVariable Long analysisId,
                                           @RequestBody(required = false) AnalysisConfirmRequest request) {
        return analysisService.confirm(user.id(), analysisId, request);
    }

    /** 删除一条分析历史（不回收已写入的薄弱点）。 */
    @DeleteMapping("/{analysisId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@CurrentUser AuthUser user, @PathVariable Long analysisId) {
        analysisService.deleteHistory(user.id(), analysisId);
    }
}
