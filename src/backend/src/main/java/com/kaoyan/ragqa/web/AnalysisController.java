package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.analysis.AnalysisService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.AnalysisConfirmRequest;
import com.kaoyan.ragqa.web.dto.AnalysisConfirmResponse;
import com.kaoyan.ragqa.web.dto.AnalysisRequest;
import com.kaoyan.ragqa.web.dto.AnalysisResponse;
import com.kaoyan.ragqa.web.dto.AnalysisSplitRequest;
import com.kaoyan.ragqa.web.dto.AnalysisSplitResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** F13 外部问答分析：拆分、同步分析、确认写薄弱点。 */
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

    /** 用户勾选确认后才写薄弱点；重复确认幂等。 */
    @PostMapping("/{analysisId}/confirm")
    public AnalysisConfirmResponse confirm(@CurrentUser AuthUser user,
                                           @PathVariable Long analysisId,
                                           @RequestBody(required = false) AnalysisConfirmRequest request) {
        return analysisService.confirm(user.id(), analysisId, request);
    }
}
