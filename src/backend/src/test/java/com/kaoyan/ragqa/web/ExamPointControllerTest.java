package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.service.exampoint.ExamPointService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.ExamPointImportResponse;
import com.kaoyan.ragqa.web.dto.ExamPointRequest;
import com.kaoyan.ragqa.web.dto.ExamPointResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 考点接口契约：路由、必填参数、空文件拒绝与状态码。 */
class ExamPointControllerTest {

    private static final AuthUser TEST_USER =
            new AuthUser(7L, "tester", "测试用户", UserRole.USER);

    private ExamPointService examPointService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        examPointService = mock(ExamPointService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new ExamPointController(examPointService))
                .setCustomArgumentResolvers(currentUserResolver())
                .build();
    }

    @Test
    void listReturnsPointsOfSelectedKnowledgeBase() throws Exception {
        when(examPointService.list(7L, 5L)).thenReturn(List.of(
                new ExamPointResponse(1L, "第2章 > 2.3 线程", "线程切换", "KEY", "重点",
                        List.of("SINGLE_CHOICE"))));

        mockMvc.perform(get("/api/exam-points").param("knowledgeBaseId", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].pointName").value("线程切换"))
                .andExpect(jsonPath("$[0].importanceLabel").value("重点"));
    }

    @Test
    void importRejectsEmptyFile() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "points.csv", "text/csv", new byte[0]);

        mockMvc.perform(multipart("/api/exam-points/import")
                        .file(file)
                        .param("knowledgeBaseId", "5"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void importPassesCsvBytesToService() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "points.csv", "text/csv",
                "章节路径,考点,重要度,题型\n第2章,线程,重点,单选\n"
                        .getBytes(StandardCharsets.UTF_8));
        when(examPointService.importCsv(eq(7L), eq(5L), any(byte[].class)))
                .thenReturn(new ExamPointImportResponse(1, 0, 1, List.of()));

        mockMvc.perform(multipart("/api/exam-points/import")
                        .file(file)
                        .param("knowledgeBaseId", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(1))
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    void deleteReturnsNoContent() throws Exception {
        mockMvc.perform(delete("/api/exam-points/9"))
                .andExpect(status().isNoContent());

        verify(examPointService).delete(7L, 9L);
    }

    @Test
    void createReturnsCreatedPoint() throws Exception {
        when(examPointService.create(eq(7L), any(ExamPointRequest.class)))
                .thenReturn(new ExamPointResponse(9L, "第2章 > 2.3 线程", "线程切换", "KEY", "重点",
                        List.of("SINGLE_CHOICE")));

        mockMvc.perform(post("/api/exam-points")
                        .contentType("application/json")
                        .content("""
                                {"knowledgeBaseId":5,"chapterPath":"第2章 > 2.3 线程",
                                 "pointName":"线程切换","importance":"KEY",
                                 "questionTypes":["SINGLE_CHOICE"]}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(9))
                .andExpect(jsonPath("$.pointName").value("线程切换"));
    }

    @Test
    void updateReturnsUpdatedPoint() throws Exception {
        when(examPointService.update(eq(7L), eq(9L), any(ExamPointRequest.class)))
                .thenReturn(new ExamPointResponse(9L, "第2章 > 2.3 线程", "线程切换（改）", "MASTER",
                        "掌握", List.of("SINGLE_CHOICE", "CALCULATION")));

        mockMvc.perform(put("/api/exam-points/9")
                        .contentType("application/json")
                        .content("""
                                {"chapterPath":"第2章 > 2.3 线程","pointName":"线程切换（改）",
                                 "importance":"MASTER","questionTypes":["SINGLE_CHOICE","CALCULATION"]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pointName").value("线程切换（改）"))
                .andExpect(jsonPath("$.importanceLabel").value("掌握"));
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
