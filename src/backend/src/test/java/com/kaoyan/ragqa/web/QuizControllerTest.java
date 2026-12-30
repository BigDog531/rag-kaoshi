package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.service.quiz.QuizGenerationService;
import com.kaoyan.ragqa.service.quiz.QuizOption;
import com.kaoyan.ragqa.service.quiz.QuizService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.CitationResponse;
import com.kaoyan.ragqa.web.dto.QuizAnswerRequest;
import com.kaoyan.ragqa.web.dto.QuizAnswerResponse;
import com.kaoyan.ragqa.web.dto.QuizFacetsResponse;
import com.kaoyan.ragqa.web.dto.QuizGenerateRequest;
import com.kaoyan.ragqa.web.dto.QuizGenerationJobResponse;
import com.kaoyan.ragqa.web.dto.QuizHistoryItemResponse;
import com.kaoyan.ragqa.web.dto.QuizHistoryResponse;
import com.kaoyan.ragqa.web.dto.QuizOverviewResponse;
import com.kaoyan.ragqa.web.dto.QuizPracticeItemResponse;
import com.kaoyan.ragqa.web.dto.QuizPracticeResponse;
import com.kaoyan.ragqa.web.dto.QuizWeakPointResponse;
import com.kaoyan.ragqa.web.dto.QuizWrongQuestionPageResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 学习闭环控制器契约：路由、状态码与响应形状；练习接口不得泄露答案字段。 */
class QuizControllerTest {

    private static final AuthUser TEST_USER =
            new AuthUser(7L, "tester", "测试用户", UserRole.USER);

    private QuizGenerationService generationService;
    private QuizService quizService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        generationService = mock(QuizGenerationService.class);
        quizService = mock(QuizService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new QuizController(generationService, quizService))
                .setCustomArgumentResolvers(currentUserResolver())
                .build();
    }

    @Test
    void generateReturnsAcceptedWithJobBody() throws Exception {
        when(generationService.start(eq(7L), any(QuizGenerateRequest.class)))
                .thenReturn(new QuizGenerationJobResponse(
                        3L, 5L, "RUNNING", 10, 0, 0, null,
                        Instant.parse("2026-11-17T08:00:00Z"), null));

        mockMvc.perform(post("/api/quiz/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"knowledgeBaseId\":5,\"count\":10}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobId").value(3))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.requestedCount").value(10));
    }

    @Test
    void overviewReturnsCounts() throws Exception {
        when(quizService.overview(7L, 5L)).thenReturn(new QuizOverviewResponse(2, 4, 6, 8, 10));

        mockMvc.perform(get("/api/quiz/overview").param("knowledgeBaseId", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueCount").value(2))
                .andExpect(jsonPath("$.unmasteredCount").value(4))
                .andExpect(jsonPath("$.masteredCount").value(6))
                .andExpect(jsonPath("$.unansweredCount").value(8))
                .andExpect(jsonPath("$.totalQuestions").value(10));
    }

    @Test
    void overviewWithoutKnowledgeBaseUsesAllScope() throws Exception {
        when(quizService.overview(7L, null)).thenReturn(new QuizOverviewResponse(1, 2, 3, 4, 5));

        mockMvc.perform(get("/api/quiz/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueCount").value(1))
                .andExpect(jsonPath("$.totalQuestions").value(5));
    }

    @Test
    void runningReturnsJobWhenOneIsRunning() throws Exception {
        when(generationService.findRunningJob(7L)).thenReturn(java.util.Optional.of(
                new QuizGenerationJobResponse(
                        3L, 5L, "RUNNING", 10, 2, 0, null,
                        Instant.parse("2026-11-17T08:00:00Z"), null)));

        mockMvc.perform(get("/api/quiz/generate/running"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(3))
                .andExpect(jsonPath("$.knowledgeBaseId").value(5))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.generatedCount").value(2));
    }

    @Test
    void runningReturnsNoContentWhenIdle() throws Exception {
        when(generationService.findRunningJob(7L)).thenReturn(java.util.Optional.empty());

        mockMvc.perform(get("/api/quiz/generate/running"))
                .andExpect(status().isNoContent());
    }

    @Test
    void practiceReturnsItemsButNeverAnswers() throws Exception {
        when(quizService.practice(7L, 5L, 5, null, null, null, null, null))
                .thenReturn(new QuizPracticeResponse(1, List.of(
                new QuizPracticeItemResponse(
                        9L, "进程和线程的核心区别是什么？",
                        List.of(new QuizOption("A", "进程是资源分配的基本单位"),
                                new QuizOption("B", "线程是资源分配的基本单位"),
                                new QuizOption("C", "两者相同"),
                                new QuizOption("D", "以上都不对")),
                        "进程管理", "第1章 操作系统 > 1.2 进程管理", "进程管理.md",
                        false, true, 2))));

        mockMvc.perform(get("/api/quiz/practice")
                        .param("knowledgeBaseId", "5")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueCount").value(1))
                .andExpect(jsonPath("$.items[0].questionId").value(9))
                .andExpect(jsonPath("$.items[0].options[0].key").value("A"))
                .andExpect(jsonPath("$.items[0].review").value(true))
                .andExpect(jsonPath("$.items[0].mastery").value(2))
                .andExpect(jsonPath("$.items[0].correctOption").doesNotExist())
                .andExpect(jsonPath("$.items[0].explanation").doesNotExist())
                .andExpect(jsonPath("$.items[0].sourceQuote").doesNotExist());
    }

    @Test
    void practicePassesExcludeIdsForRotation() throws Exception {
        when(quizService.practice(7L, 5L, 5, List.of(9L, 10L), null, null, null, null))
                .thenReturn(new QuizPracticeResponse(0, List.of(
                        new QuizPracticeItemResponse(
                                11L, "分段与分页的区别是什么？",
                                List.of(new QuizOption("A", "分段按逻辑划分"),
                                        new QuizOption("B", "分页按物理划分"),
                                        new QuizOption("C", "两者相同"),
                                        new QuizOption("D", "以上都不对")),
                                "内存管理", "第3章 内存管理", "内存管理.md",
                                false, false, 0))));

        mockMvc.perform(get("/api/quiz/practice")
                        .param("knowledgeBaseId", "5")
                        .param("limit", "5")
                        .param("exclude", "9,10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].questionId").value(11));
    }

    @Test
    void practicePassesFilterAndWrongMode() throws Exception {
        when(quizService.practice(7L, 5L, 5, null, "数据结构", "线性表", "顺序表", "wrong"))
                .thenReturn(new QuizPracticeResponse(2, List.of(
                        new QuizPracticeItemResponse(
                                12L, "顺序表的插入平均移动多少元素？",
                                List.of(new QuizOption("A", "n/2")),
                                "顺序表", "408 数据结构 · 线性表 > 顺序表", "线性表.md",
                                true, false, 1, "数据结构", "线性表"))));

        mockMvc.perform(get("/api/quiz/practice")
                        .param("knowledgeBaseId", "5")
                        .param("limit", "5")
                        .param("subject", "数据结构")
                        .param("chapter", "线性表")
                        .param("tag", "顺序表")
                        .param("mode", "wrong"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].subject").value("数据结构"))
                .andExpect(jsonPath("$.items[0].chapter").value("线性表"));
    }

    @Test
    void facetsReturnSubjectTree() throws Exception {
        when(quizService.facets(7L, 5L)).thenReturn(new QuizFacetsResponse(List.of(
                new QuizFacetsResponse.SubjectFacet("数据结构", 2, List.of(
                        new QuizFacetsResponse.ChapterFacet("线性表", 2, List.of(
                                new QuizFacetsResponse.TagFacet("顺序表", 2))))))));

        mockMvc.perform(get("/api/quiz/facets").param("knowledgeBaseId", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subjects[0].name").value("数据结构"))
                .andExpect(jsonPath("$.subjects[0].chapters[0].tags[0].name").value("顺序表"));
    }

    @Test
    void wrongQuestionsPassPagingParams() throws Exception {
        when(quizService.wrongQuestions(7L, 5L, "操作系统", null, null, 20, 40))
                .thenReturn(new QuizWrongQuestionPageResponse(1, List.of()));

        mockMvc.perform(get("/api/quiz/wrong-questions")
                        .param("knowledgeBaseId", "5")
                        .param("subject", "操作系统")
                        .param("limit", "20")
                        .param("offset", "40"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void historyReturnsStatsAndItems() throws Exception {
        when(quizService.history(7L, 5L, null, null, null, 2, 10))
                .thenReturn(new QuizHistoryResponse(25, 2, 10, 15, 0.6, 42000,
                        List.of(new QuizHistoryItemResponse(
                                100L, 9L, "题干", "操作系统", "进程管理", "第1章", "进程管理",
                                "B", "A", false, "解析", "原文", "进程管理.md", false,
                                5000, Instant.parse("2026-11-20T08:00:00Z")))));

        mockMvc.perform(get("/api/quiz/history")
                        .param("knowledgeBaseId", "5")
                        .param("page", "2")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(25))
                .andExpect(jsonPath("$.accuracy").value(0.6))
                .andExpect(jsonPath("$.items[0].durationMs").value(5000));
    }

    @Test
    void answerReturnsGradeAndCitation() throws Exception {
        when(quizService.answer(eq(7L), eq(9L), any(QuizAnswerRequest.class)))
                .thenReturn(new QuizAnswerResponse(
                        true, "A", "进程是资源分配的基本单位。",
                        "进程是资源分配的基本单位", "第1章 操作系统\n进程是资源分配的基本单位。",
                        "进程管理.md", false,
                        List.of(new CitationResponse(1, 11L, 12L, "进程管理.md",
                                "进程是资源分配的基本单位", 0.0)),
                        "进程管理", "第1章 操作系统 > 1.2 进程管理",
                        3, Instant.parse("2026-11-20T08:00:00Z"), false, null));

        mockMvc.perform(post("/api/quiz/questions/9/answer")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"choice\":\"A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correct").value(true))
                .andExpect(jsonPath("$.correctOption").value("A"))
                .andExpect(jsonPath("$.mastery").value(3))
                .andExpect(jsonPath("$.mastered").value(false))
                .andExpect(jsonPath("$.citations[0].chunkId").value(11));
    }

    @Test
    void deleteQuestionReturnsNoContent() throws Exception {
        mockMvc.perform(delete("/api/quiz/questions/9"))
                .andExpect(status().isNoContent());

        verify(quizService).deleteQuestion(7L, 9L);
    }

    @Test
    void weakPointsReturnList() throws Exception {
        when(quizService.weakPoints(7L, null)).thenReturn(List.of(
                new QuizWeakPointResponse(1L, null, null, "进程管理", "第1章 操作系统",
                        2, 3, 1, Instant.parse("2026-11-17T08:00:00Z"),
                        Instant.parse("2026-11-20T08:00:00Z"))));

        mockMvc.perform(get("/api/quiz/weak-points"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tag").value("进程管理"))
                .andExpect(jsonPath("$[0].mastery").value(2))
                .andExpect(jsonPath("$[0].knowledgeBaseId").value(nullValue()));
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
