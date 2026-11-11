package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.config.LlmProperties;
import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.service.chat.RagChatPreparation;
import com.kaoyan.ragqa.service.chat.RagChatService;
import com.kaoyan.ragqa.service.llm.ChatException;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.CitationResponse;
import com.kaoyan.ragqa.web.dto.RagChatResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 问答控制器契约测试：mock 掉编排服务，只验证 HTTP 状态码、响应形状与 SSE 事件顺序。
 */
class RagChatControllerTest {

    private static final LlmProperties PROPERTIES = new LlmProperties(
            "deepseek", "http://llm.test", "deepseek-chat",
            0.3, 1024, 5000, 3, 10);

    private static final LlmConfig LLM_CONFIG = new LlmConfig(
            "deepseek", "http://llm.test", "test-key", "deepseek-chat", null, null);

    private static final ResolvedLlmConfig RESOLVED_CONFIG =
            new ResolvedLlmConfig(1L, "测试档案", LLM_CONFIG, null, null);

    private static final AuthUser TEST_USER = new AuthUser(1L, "admin", "管理员", UserRole.ADMIN);

    private static final List<CitationResponse> CITATIONS = List.of(
            new CitationResponse(1, 1001L, 247L, "408-计算机网络.md", "CSMA/CD 片段", 0.75));

    private RagChatService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(RagChatService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new RagChatController(service, new SyncTaskExecutor(), PROPERTIES))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(currentUserResolver())
                .build();
    }

    @Test
    void syncChatReturnsFullResponseShape() throws Exception {
        RagChatPreparation preparation = preparation(true, CITATIONS);
        RagChatResponse response = new RagChatResponse(
                12L, 88L, "CSMA/CD 先听后发[1]", true, CITATIONS, "deepseek-chat", false);
        when(service.prepare(eq(1L), any(), any())).thenReturn(preparation);
        when(service.chat(preparation)).thenReturn(response);

        mockMvc.perform(post("/api/knowledge-bases/1/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"CSMA/CD 怎么冲突检测\",\"sessionId\":12}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value(12))
                .andExpect(jsonPath("$.assistantMessageId").value(88))
                .andExpect(jsonPath("$.answer").value("CSMA/CD 先听后发[1]"))
                .andExpect(jsonPath("$.grounded").value(true))
                .andExpect(jsonPath("$.citations[0].index").value(1))
                .andExpect(jsonPath("$.citations[0].documentId").value(247))
                .andExpect(jsonPath("$.model").value("deepseek-chat"))
                .andExpect(jsonPath("$.streamed").value(false));
    }

    @Test
    void validationErrorReturns400() throws Exception {
        when(service.prepare(eq(1L), any(), any())).thenThrow(new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "问题不能为空"));

        mockMvc.perform(post("/api/knowledge-bases/1/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("问题不能为空"));
    }

    @Test
    void unknownKnowledgeBaseReturns404() throws Exception {
        when(service.prepare(eq(99L), any(), any())).thenThrow(new ResponseStatusException(
                HttpStatus.NOT_FOUND, "知识库不存在: 99"));

        mockMvc.perform(post("/api/knowledge-bases/99/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"CSMA/CD\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("知识库不存在: 99"));
    }

    @Test
    void modelFailureReturns502() throws Exception {
        RagChatPreparation preparation = preparation(true, CITATIONS);
        when(service.prepare(eq(1L), any(), any())).thenReturn(preparation);
        when(service.chat(preparation))
                .thenThrow(new ChatException("启用大模型必须配置 LLM_API_KEY"));

        mockMvc.perform(post("/api/knowledge-bases/1/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"CSMA/CD\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("启用大模型必须配置 LLM_API_KEY"));
    }

    @Test
    void streamEmitsCitationsThenDeltasThenDone() throws Exception {
        RagChatPreparation preparation = preparation(true, CITATIONS);
        RagChatResponse response = new RagChatResponse(
                12L, 88L, "清理后答案[1]", true, CITATIONS, "deepseek-chat", true);
        when(service.prepare(eq(1L), any(), any())).thenReturn(preparation);
        when(service.streamAnswer(eq(preparation), any())).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Consumer<String> onDelta = invocation.getArgument(1);
            onDelta.accept("数据");
            onDelta.accept("链路层");
            return response;
        });

        MvcResult async = mockMvc.perform(post("/api/knowledge-bases/1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"CSMA/CD\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        String body = mockMvc.perform(asyncDispatch(async))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("event:citations")
                .contains("event:delta")
                .contains("event:done")
                .contains("数据")
                .contains("链路层")
                .contains("messageId")
                .contains("清理后答案[1]");
        assertThat(body.indexOf("event:citations")).isLessThan(body.indexOf("event:delta"));
        assertThat(body.indexOf("event:delta")).isLessThan(body.indexOf("event:done"));
    }

    @Test
    void streamFailureEmitsErrorEvent() throws Exception {
        RagChatPreparation preparation = preparation(true, CITATIONS);
        when(service.prepare(eq(1L), any(), any())).thenReturn(preparation);
        when(service.streamAnswer(eq(preparation), any()))
                .thenThrow(new ChatException("大模型接口返回 HTTP 401"));

        MvcResult async = mockMvc.perform(post("/api/knowledge-bases/1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"CSMA/CD\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        String body = mockMvc.perform(asyncDispatch(async))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("event:citations")
                .contains("event:error")
                .contains("HTTP 401");
    }

    @Test
    void rejectedStreamReturns503() throws Exception {
        RagChatPreparation preparation = preparation(true, CITATIONS);
        when(service.prepare(eq(1L), any(), any())).thenReturn(preparation);
        TaskExecutor rejecting = command -> {
            throw new RejectedExecutionException("队列已满");
        };
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new RagChatController(service, rejecting, PROPERTIES))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(currentUserResolver())
                .build();

        mockMvc.perform(post("/api/knowledge-bases/1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"CSMA/CD\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("问答并发已满，请稍后重试"));
    }

    private static RagChatPreparation preparation(boolean grounded, List<CitationResponse> citations) {
        return new RagChatPreparation(
                7L, 12L, 12L, "CSMA/CD", null, 0L, false,
                new ChatRequest("系统提示", "问题：CSMA/CD", null),
                grounded, citations, RESOLVED_CONFIG, null);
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
