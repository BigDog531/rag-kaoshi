package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.service.analysis.AnalysisService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.AnalysisConfirmRequest;
import com.kaoyan.ragqa.web.dto.AnalysisConfirmResponse;
import com.kaoyan.ragqa.web.dto.AnalysisItemResponse;
import com.kaoyan.ragqa.web.dto.AnalysisRequest;
import com.kaoyan.ragqa.web.dto.AnalysisResponse;
import com.kaoyan.ragqa.web.dto.AnalysisSplitResponse;
import com.kaoyan.ragqa.web.dto.CitationResponse;
import com.kaoyan.ragqa.web.dto.QuizWeakPointResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** F13 控制器契约：路由、状态码、响应形状；确认接口必须带分析 id。 */
class AnalysisControllerTest {

    private static final AuthUser TEST_USER =
            new AuthUser(7L, "tester", "测试用户", UserRole.USER);

    private AnalysisService analysisService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        analysisService = mock(AnalysisService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new AnalysisController(analysisService))
                .setCustomArgumentResolvers(currentUserResolver())
                .build();
    }

    @Test
    void splitReturnsThreeSectionsAndStrategy() throws Exception {
        when(analysisService.split("题目：A 回答：B")).thenReturn(
                new AnalysisSplitResponse("A", "B", "", "MARKERS"));

        mockMvc.perform(post("/api/analysis/split")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"题目：A 回答：B\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question").value("A"))
                .andExpect(jsonPath("$.externalAnswer").value("B"))
                .andExpect(jsonPath("$.strategy").value("MARKERS"));
    }

    @Test
    void splitWithoutQuestionReturnsBadRequest() throws Exception {
        when(analysisService.split(any())).thenThrow(new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "没拆出题目，请手动填写三栏后再分析"));

        mockMvc.perform(post("/api/analysis/split")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"回答：只有回答\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void analyzeReturnsPreviewWithItemsAndCitations() throws Exception {
        when(analysisService.analyze(eq(7L), any(AnalysisRequest.class)))
                .thenReturn(new AnalysisResponse(
                        31L, "PREVIEW", "HAS_ERROR",
                        "外部回答把 CSMA/CD 与 CSMA/CA 写反了。", "注意共享介质前提。",
                        List.of(new AnalysisItemResponse(
                                0, "CSMA/CD 用于无线局域网", "ERROR",
                                "CSMA/CD 用于半双工共享式以太网",
                                "CSMA/CD 用于半双工共享式以太网",
                                "差错控制", "第3章 > 3.4 差错控制",
                                11L, 12L, "第3章 数据链路层.md")),
                        List.of(new CitationResponse(1, 11L, 12L, "第3章 数据链路层.md",
                                "CSMA/CD 用于半双工共享式以太网", 0.93))));

        mockMvc.perform(post("/api/analysis")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"knowledgeBaseId":5,
                                 "question":"CSMA/CD 的适用场景是什么？",
                                 "externalAnswer":"CSMA/CD 用于无线局域网。",
                                 "userAnswer":"共享介质。",
                                 "note":"某 AI 的回答"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysisId").value(31))
                .andExpect(jsonPath("$.status").value("PREVIEW"))
                .andExpect(jsonPath("$.verdict").value("HAS_ERROR"))
                .andExpect(jsonPath("$.items[0].verdict").value("ERROR"))
                .andExpect(jsonPath("$.items[0].sourceQuote")
                        .value("CSMA/CD 用于半双工共享式以太网"))
                .andExpect(jsonPath("$.citations[0].index").value(1));
    }

    @Test
    void analyzeWithoutBodyReturnsBadRequest() throws Exception {
        mockMvc.perform(post("/api/analysis").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
    }

    @Test
    void confirmReturnsWrittenWeakPoints() throws Exception {
        when(analysisService.confirm(eq(7L), eq(31L), any(AnalysisConfirmRequest.class)))
                .thenReturn(new AnalysisConfirmResponse(31L, false, 1,
                        List.of(new QuizWeakPointResponse(
                                9L, 5L, "408 资料库", "差错控制", "第3章 > 3.4 差错控制",
                                0, 0, 1,
                                Instant.parse("2026-11-19T08:00:00Z"),
                                Instant.parse("2026-11-20T08:00:00Z")))));

        mockMvc.perform(post("/api/analysis/31/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemIndexes\":[0]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyConfirmed").value(false))
                .andExpect(jsonPath("$.confirmedCount").value(1))
                .andExpect(jsonPath("$.weakPoints[0].tag").value("差错控制"))
                .andExpect(jsonPath("$.weakPoints[0].wrongCount").value(1));
    }

    @Test
    void confirmWithoutIndexesReturnsBadRequest() throws Exception {
        when(analysisService.confirm(eq(7L), eq(31L), any())).thenThrow(
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要写入薄弱点的错误条目"));

        mockMvc.perform(post("/api/analysis/31/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itemIndexes\":[]}"))
                .andExpect(status().isBadRequest());
    }

    /** standaloneSetup 不经过 AuthInterceptor，这里补一个固定登录用户的解析器。 */
    private static HandlerMethodArgumentResolver currentUserResolver() {
        return new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter parameter) {
                return parameter.hasParameterAnnotation(CurrentUser.class);
            }

            @Override
            public Object resolveArgument(MethodParameter parameter,
                                          ModelAndViewContainer mavContainer,
                                          NativeWebRequest webRequest,
                                          WebDataBinderFactory binderFactory) {
                return TEST_USER;
            }
        };
    }
}
