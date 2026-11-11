package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.repository.LlmUsageQueryRepository;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.UsageRecordResponse;
import com.kaoyan.ragqa.web.dto.UsageSummaryResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LlmUsageControllerTest {

    private static final AuthUser USER = new AuthUser(7L, "tester", "测试用户", UserRole.USER);

    private LlmUsageQueryRepository repository;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        repository = mock(LlmUsageQueryRepository.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new LlmUsageController(repository))
                .setCustomArgumentResolvers(currentUserResolver())
                .build();
    }

    @Test
    void returnsSummaryForCurrentUser() throws Exception {
        when(repository.summary(eq(7L), eq(7))).thenReturn(new UsageSummaryResponse(
                2, 1, 30, 15, 0, new BigDecimal("0.0012"),
                List.of(new UsageSummaryResponse.ModelUsage(
                        "deepseek-chat", 2, 30, 15, new BigDecimal("0.0012")))));

        mockMvc.perform(get("/api/usage/summary").param("days", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requests").value(2))
                .andExpect(jsonPath("$.cachedRequests").value(1))
                .andExpect(jsonPath("$.byModel[0].model").value("deepseek-chat"));
    }

    @Test
    void returnsRecentRecords() throws Exception {
        when(repository.recent(eq(7L), eq(20))).thenReturn(List.of(new UsageRecordResponse(
                1L, Instant.parse("2026-11-10T10:00:00Z"), "deepseek", "deepseek-chat",
                "CHAT_SYNC", 12, 5, false, false, true, 800, null, null)));

        mockMvc.perform(get("/api/usage/records").param("limit", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].model").value("deepseek-chat"))
                .andExpect(jsonPath("$[0].inputTokens").value(12));
    }

    @Test
    void rejectsOutOfRangeDays() throws Exception {
        mockMvc.perform(get("/api/usage/summary").param("days", "0"))
                .andExpect(status().isBadRequest());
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
                return USER;
            }
        };
    }
}
