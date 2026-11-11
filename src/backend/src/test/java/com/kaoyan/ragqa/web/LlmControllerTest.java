package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.config.LlmProperties;
import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.service.llm.ChatException;
import com.kaoyan.ragqa.service.llm.ChatModel;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.LlmUsageRecorder;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 调试接口契约测试：用假 ChatModel，不连库、不联网，验证 HTTP 形状与 SSE 协议。
 */
class LlmControllerTest {

    private static final LlmProperties PROPERTIES = new LlmProperties(
            "deepseek", "http://llm.test", "deepseek-chat",
            0.3, 1024, 5000, 3, 10);

    private static final LlmConfig LLM_CONFIG = new LlmConfig(
            "deepseek", "http://llm.test", "test-key", "deepseek-chat", null, null);

    private static final ResolvedLlmConfig RESOLVED_CONFIG =
            new ResolvedLlmConfig(1L, "测试档案", LLM_CONFIG, null, null);

    private static final AuthUser TEST_USER = new AuthUser(1L, "admin", "管理员", UserRole.ADMIN);

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = mockMvcWith(new FakeChatModel(null), new SyncTaskExecutor());
    }

    @Test
    void chatReturnsContentAndModel() throws Exception {
        mockMvc.perform(post("/api/llm/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"数据链路层是什么\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("你好"))
                .andExpect(jsonPath("$.model").value("deepseek-chat"))
                .andExpect(jsonPath("$.streamed").value(false));
    }

    @Test
    void blankPromptReturns400() throws Exception {
        mockMvc.perform(post("/api/llm/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("提示语不能为空"));
    }

    @Test
    void chatExceptionReturns502WithReadableMessage() throws Exception {
        mockMvc = mockMvcWith(new FakeChatModel(new ChatException("启用大模型必须配置 LLM_API_KEY")),
                new SyncTaskExecutor());

        mockMvc.perform(post("/api/llm/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"你好\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("启用大模型必须配置 LLM_API_KEY"));
    }

    @Test
    void streamEmitsDeltaAndDoneEvents() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/llm/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"数据链路层是什么\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("event:delta")))
                .andExpect(content().string(containsString("数据")))
                .andExpect(content().string(containsString("event:done")))
                .andExpect(content().string(containsString("deepseek-chat")));
    }

    @Test
    void streamEmitsErrorEventWhenModelFails() throws Exception {
        mockMvc = mockMvcWith(new FakeChatModel(new ChatException("大模型接口返回 HTTP 401")),
                new SyncTaskExecutor());

        MvcResult result = mockMvc.perform(post("/api/llm/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"你好\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("event:error")))
                .andExpect(content().string(containsString("HTTP 401")));
    }

    @Test
    void rejectedStreamReturns503() throws Exception {
        TaskExecutor rejecting = command -> {
            throw new RejectedExecutionException("队列已满");
        };
        mockMvc = mockMvcWith(new FakeChatModel(null), rejecting);

        mockMvc.perform(post("/api/llm/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"你好\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("大模型并发已满，请稍后重试"));
    }

    private static MockMvc mockMvcWith(ChatModel chatModel, TaskExecutor executor) {
        LlmConfigResolver resolver = mock(LlmConfigResolver.class);
        when(resolver.resolve(any())).thenReturn(RESOLVED_CONFIG);
        LlmGateway gateway = new LlmGateway(chatModel, mock(LlmUsageRecorder.class));
        return MockMvcBuilders.standaloneSetup(
                        new LlmController(gateway, executor, PROPERTIES, resolver))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(currentUserResolver())
                .build();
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

    private static final class FakeChatModel implements ChatModel {

        private final RuntimeException failure;

        private FakeChatModel(RuntimeException failure) {
            this.failure = failure;
        }

        @Override
        public ChatResult chat(ChatRequest request, LlmConfig config) {
            if (failure != null) {
                throw failure;
            }
            return new ChatResult("你好", "deepseek-chat", false);
        }

        @Override
        public ChatResult chatStream(ChatRequest request, LlmConfig config, Consumer<String> onDelta) {
            if (failure != null) {
                throw failure;
            }
            onDelta.accept("数据");
            onDelta.accept("链路层");
            return new ChatResult("数据链路层", "deepseek-chat", true);
        }

        @Override
        public boolean supportsStreaming() {
            return true;
        }
    }
}
