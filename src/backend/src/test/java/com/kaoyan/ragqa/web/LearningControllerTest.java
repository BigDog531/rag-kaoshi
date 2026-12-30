package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.service.learning.LearningService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.LearningNextActionResponse;
import com.kaoyan.ragqa.web.dto.LearningOverviewResponse;
import com.kaoyan.ragqa.web.dto.LearningRecordCountsResponse;
import com.kaoyan.ragqa.web.dto.LearningRecordPageResponse;
import com.kaoyan.ragqa.web.dto.LearningRecordResponse;
import com.kaoyan.ragqa.web.dto.LearningWeeklyResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskGenerateRequest;
import com.kaoyan.ragqa.web.dto.ReviewTaskGenerateResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskListResponse;
import com.kaoyan.ragqa.web.dto.ReviewTaskResponse;
import com.kaoyan.ragqa.web.dto.WeakChapterResponse;
import com.kaoyan.ragqa.web.dto.WeakTagResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 学习闭环控制器契约：路由、查询参数透传与响应形状。 */
class LearningControllerTest {

    private static final AuthUser TEST_USER =
            new AuthUser(7L, "tester", "测试用户", UserRole.USER);

    private LearningService learningService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        learningService = mock(LearningService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new LearningController(learningService))
                .setCustomArgumentResolvers(currentUserResolver())
                .build();
    }

    @Test
    void overviewReturnsLoopState() throws Exception {
        Instant now = Instant.parse("2026-12-28T05:00:00Z");
        WeakChapterResponse chapter = new WeakChapterResponse(5L, "四大件", "计算机网络", "数据链路层",
                3, 1, 2, 0.3333, 2, 2, 1, 0, 73, "WEAK", 1,
                List.of(new WeakTagResponse("CSMA/CD", 0, 1, 2, now)));
        when(learningService.overview(7L, 5L)).thenReturn(new LearningOverviewResponse(
                new LearningRecordCountsResponse(3, 1, 2, 6),
                new LearningWeeklyResponse(3, 2, 0.6667, 0, 0, 0.0, null, 2, 1),
                1, 2, 1,
                List.of(chapter),
                List.of(chapter),
                1, 1, 1, null,
                new LearningNextActionResponse("DO_TASK", "有 1 个进行中的复习任务，先完成它们")));

        mockMvc.perform(get("/api/learning/overview").param("knowledgeBaseId", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.records.total").value(6))
                .andExpect(jsonPath("$.records.quiz").value(3))
                .andExpect(jsonPath("$.weakChapterCount").value(1))
                .andExpect(jsonPath("$.weakChapters[0].chapter").value("数据链路层"))
                .andExpect(jsonPath("$.weakChapters[0].weakScore").value(73))
                .andExpect(jsonPath("$.allWeakChapters[0].chapter").value("数据链路层"))
                .andExpect(jsonPath("$.allWeakChapters[0].weakScore").value(73))
                .andExpect(jsonPath("$.openTaskCount").value(1))
                .andExpect(jsonPath("$.nextAction.code").value("DO_TASK"));
    }

    @Test
    void weakChaptersReturnList() throws Exception {
        when(learningService.weakChapters(7L, null)).thenReturn(List.of(
                new WeakChapterResponse(5L, "四大件", "操作系统", "进程管理",
                        2, 0, 2, 0.0, 1, 1, 1, 0, 100, "WEAK", 0, List.of())));

        mockMvc.perform(get("/api/learning/weak-chapters"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].subject").value("操作系统"))
                .andExpect(jsonPath("$[0].level").value("WEAK"))
                .andExpect(jsonPath("$[0].weakTags").isArray());
    }

    @Test
    void recordsPassTypeAndPagingParams() throws Exception {
        when(learningService.records(7L, 5L, "QUIZ", 10, 20)).thenReturn(
                new LearningRecordPageResponse(3, 10, 20,
                        new LearningRecordCountsResponse(3, 1, 2, 6),
                        List.of(new LearningRecordResponse("QUIZ", 11L, 5L, "四大件",
                                "CSMA/CD 适用于哪种以太网？", "计算机网络", "数据链路层", "CSMA/CD",
                                true, null, Instant.parse("2026-12-28T05:00:00Z")))));

        mockMvc.perform(get("/api/learning/records")
                        .param("knowledgeBaseId", "5")
                        .param("type", "QUIZ")
                        .param("limit", "10")
                        .param("offset", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.counts.total").value(6))
                .andExpect(jsonPath("$.items[0].type").value("QUIZ"))
                .andExpect(jsonPath("$.items[0].correct").value(true))
                .andExpect(jsonPath("$.items[0].tag").value("CSMA/CD"));

        verify(learningService).records(7L, 5L, "QUIZ", 10, 20);
    }

    @Test
    void reviewTasksPassStatusAndLimit() throws Exception {
        when(learningService.reviewTasks(7L, 5L, "OPEN", 20)).thenReturn(
                new ReviewTaskListResponse(1, 2, List.of(taskResponse(9L, "OPEN"))));

        mockMvc.perform(get("/api/learning/review-tasks")
                        .param("knowledgeBaseId", "5")
                        .param("status", "OPEN")
                        .param("limit", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openCount").value(1))
                .andExpect(jsonPath("$.doneCount").value(2))
                .andExpect(jsonPath("$.items[0].id").value(9))
                .andExpect(jsonPath("$.items[0].taskType").value("PRACTICE"))
                .andExpect(jsonPath("$.items[0].targetCount").value(3));
    }

    @Test
    void generateReviewTasksReturnsCreatedTasks() throws Exception {
        when(learningService.generateTasks(eq(7L), any(ReviewTaskGenerateRequest.class)))
                .thenReturn(new ReviewTaskGenerateResponse(1, 0, "已生成 1 个针对性复习任务",
                        List.of(taskResponse(9L, "OPEN"))));

        mockMvc.perform(post("/api/learning/review-tasks/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"knowledgeBaseId\":5,\"chapter\":\"数据链路层\",\"count\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(1))
                .andExpect(jsonPath("$.message").value("已生成 1 个针对性复习任务"))
                .andExpect(jsonPath("$.tasks[0].id").value(9));

        ArgumentCaptor<ReviewTaskGenerateRequest> captor =
                ArgumentCaptor.forClass(ReviewTaskGenerateRequest.class);
        verify(learningService).generateTasks(eq(7L), captor.capture());
        assertThat(captor.getValue().knowledgeBaseId()).isEqualTo(5L);
        assertThat(captor.getValue().chapter()).isEqualTo("数据链路层");
        assertThat(captor.getValue().count()).isEqualTo(2);
    }

    @Test
    void completeReviewTaskReturnsDoneTask() throws Exception {
        when(learningService.completeReviewTask(7L, 9L)).thenReturn(taskResponse(9L, "DONE"));

        mockMvc.perform(post("/api/learning/review-tasks/9/complete"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(9))
                .andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.feedback").value("已回看「差错控制」相关资料"));
    }

    @Test
    void overviewWithoutKnowledgeBaseCoversAll() throws Exception {
        when(learningService.overview(eq(7L), isNull())).thenReturn(new LearningOverviewResponse(
                new LearningRecordCountsResponse(0, 0, 0, 0),
                new LearningWeeklyResponse(0, 0, 0.0, 0, 0, 0.0, null, 0, 0),
                0, 0, 0, List.of(), List.of(), 0, 0, 0, null,
                new LearningNextActionResponse("START_LEARNING", "先做一组题")));

        mockMvc.perform(get("/api/learning/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextAction.code").value("START_LEARNING"));
    }

    private static ReviewTaskResponse taskResponse(long id, String status) {
        return new ReviewTaskResponse(id, 5L, "四大件", "PRACTICE", "计算机网络", "数据链路层",
                "CSMA/CD", "408-计算机网络-数据链路层 > 5. 介质访问控制",
                "巩固「CSMA/CD」· 数据链路层", "答错 1 次、答对 0 次，当前掌握度 0/5",
                3, 1, 1, 1.0, status, 0, status.equals("DONE") ? 1 : null,
                status.equals("DONE") ? "已回看「差错控制」相关资料" : null,
                Instant.parse("2026-12-28T05:00:00Z"), Instant.parse("2026-12-28T05:10:00Z"),
                status.equals("DONE") ? Instant.parse("2026-12-28T05:10:00Z") : null);
    }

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
