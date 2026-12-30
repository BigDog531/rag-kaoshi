package com.kaoyan.ragqa.service.llm;

import com.kaoyan.ragqa.config.LlmProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * OpenAI 兼容适配层的单元测试：校验真实 HTTP 形状、重试边界与 SSE 解析。
 * 全部走 MockRestServiceServer，不联网、不需要真实 Key。
 */
class OpenAiCompatChatModelTest {

    private static final String BASE_URL = "http://llm.test";

    private static final LlmConfig CONFIG = new LlmConfig(
            "deepseek", BASE_URL, "test-key", "deepseek-chat", null, null);

    private MockRestServiceServer server;
    private OpenAiCompatChatModel model;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        model = new OpenAiCompatChatModel(properties(BASE_URL, "deepseek-chat", 3), builder);
    }

    @Test
    void sendsOpenAiCompatibleRequestAndReturnsContent() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-key"))
                .andExpect(content().string(containsString("\"model\":\"deepseek-chat\"")))
                .andExpect(content().string(containsString("\"stream\":false")))
                .andExpect(content().string(containsString("\"role\":\"system\"")))
                .andExpect(content().string(containsString("只依据资料回答")))
                .andExpect(content().string(containsString("数据链路层是什么")))
                .andExpect(content().string(containsString("\"temperature\":0.3")))
                .andExpect(content().string(containsString("\"max_tokens\":1024")))
                .andRespond(withSuccess(responseJson("deepseek-chat", "数据链路层负责相邻节点之间的数据传输"),
                        MediaType.APPLICATION_JSON));

        ChatResult result = model.chat(new ChatRequest("只依据资料回答", "数据链路层是什么", null), CONFIG);

        assertThat(result.content()).isEqualTo("数据链路层负责相邻节点之间的数据传输");
        assertThat(result.model()).isEqualTo("deepseek-chat");
        assertThat(result.streamed()).isFalse();
        server.verify();
    }

    @Test
    void usesRequestTemperatureAndOmitsBlankSystemPrompt() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andExpect(content().string(containsString("\"temperature\":0.8")))
                .andExpect(content().string(not(containsString("\"role\":\"system\""))))
                .andRespond(withSuccess(responseJson("deepseek-chat", "好的"), MediaType.APPLICATION_JSON));

        model.chat(new ChatRequest("   ", "你好", 0.8), CONFIG);

        server.verify();
    }

    @Test
    void rejectsBlankPromptWithoutHttpCall() {
        assertThatThrownBy(() -> model.chat(ChatRequest.of("   "), CONFIG))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("提示语不能为空");

        server.verify();
    }

    @Test
    void reportsMissingApiKeyWithoutHttpCall() {
        OpenAiCompatChatModel noKey = new OpenAiCompatChatModel(
                properties(BASE_URL, "deepseek-chat", 3), RestClient.builder());
        LlmConfig blankKey = new LlmConfig(
                "deepseek", BASE_URL, "", "deepseek-chat", null, null);

        assertThatThrownBy(() -> noKey.chat(ChatRequest.of("你好"), blankKey))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("API Key");

        server.verify();
    }

    @Test
    void sendsHistoryBetweenSystemAndCurrentQuestionInOrder() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andExpect(content().string(containsString("\"role\":\"system\"")))
                .andExpect(content().string(
                        matchesPattern(".*\"messages\":\\[.*第一问.*第一答.*第二问.*")))
                .andRespond(withSuccess(responseJson("deepseek-chat", "第二轮回答"),
                        MediaType.APPLICATION_JSON));

        model.chat(new ChatRequest("系统提示", "第二问", null,
                List.of(ChatTurn.user("第一问"), ChatTurn.assistant("第一答"))), CONFIG);

        server.verify();
    }

    @Test
    void emptyHistoryKeepsF6RequestShape() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andExpect(content().string(containsString("\"role\":\"system\"")))
                .andExpect(content().string(containsString("\"role\":\"user\"")))
                .andExpect(content().string(not(containsString("\"role\":\"assistant\""))))
                .andRespond(withSuccess(responseJson("deepseek-chat", "好的"),
                        MediaType.APPLICATION_JSON));

        model.chat(new ChatRequest("系统提示", "你好", null), CONFIG);

        server.verify();
    }

    @Test
    void retriesServerErrorThenSucceeds() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess(responseJson("deepseek-chat", "重试成功"), MediaType.APPLICATION_JSON));

        ChatResult result = model.chat(ChatRequest.of("你好"), CONFIG);

        assertThat(result.content()).isEqualTo("重试成功");
        server.verify();
    }

    @Test
    void doesNotRetryUnauthorized() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> model.chat(ChatRequest.of("你好"), CONFIG))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("HTTP 401")
                .hasMessageContaining("API Key");
        server.verify();
    }

    @Test
    void rejectsRedirectWithoutFollowing() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withStatus(HttpStatus.FOUND)
                        .location(URI.create("http://127.0.0.1:8080/internal")));

        assertThatThrownBy(() -> model.chat(ChatRequest.of("你好"), CONFIG))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("重定向");
        server.verify();
    }

    @Test
    void failsAfterMaxAttempts() {
        for (int i = 0; i < 3; i++) {
            server.expect(requestTo(BASE_URL + "/chat/completions"))
                    .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        }

        assertThatThrownBy(() -> model.chat(ChatRequest.of("你好"), CONFIG))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("已尝试 3 次");
        server.verify();
    }

    /** D99：空 choices / 空正文视为瞬态失败，最多重试 1 次；第二次仍空才报错。 */
    @Test
    void retriesEmptyContentOnceThenSucceeds() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess("{\"model\":\"deepseek-chat\",\"choices\":[]}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess(responseJson("deepseek-chat", "第二次有内容"), MediaType.APPLICATION_JSON));

        ChatResult result = model.chat(ChatRequest.of("你好"), CONFIG);

        assertThat(result.content()).isEqualTo("第二次有内容");
        server.verify();
    }

    @Test
    void rejectsEmptyChoicesAfterOneRetry() {
        for (int i = 0; i < 2; i++) {
            server.expect(requestTo(BASE_URL + "/chat/completions"))
                    .andRespond(withSuccess("{\"model\":\"deepseek-chat\",\"choices\":[]}",
                            MediaType.APPLICATION_JSON));
        }

        assertThatThrownBy(() -> model.chat(ChatRequest.of("你好"), CONFIG))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("返回内容为空")
                .hasMessageContaining("已重试 1 次");
        server.verify();
    }

    @Test
    void streamsDeltasInOrderAndStopsAtDone() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andExpect(content().string(containsString("\"stream\":true")))
                .andRespond(withSuccess(streamBody(
                                "{\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}",
                                "{\"choices\":[{\"delta\":{\"content\":\"数据\"}}]}",
                                "{\"choices\":[{\"delta\":{\"content\":\"链路层\"}}]}",
                                "{\"choices\":[{\"delta\":{\"reasoning_content\":\"思考中\"}}]}"),
                        MediaType.TEXT_EVENT_STREAM));

        List<String> deltas = new ArrayList<>();
        ChatResult result = model.chatStream(ChatRequest.of("数据链路层是什么"), CONFIG, deltas::add);

        assertThat(deltas).containsExactly("数据", "链路层");
        assertThat(result.content()).isEqualTo("数据链路层");
        assertThat(result.streamed()).isTrue();
        assertThat(result.model()).isEqualTo("deepseek-chat");
        server.verify();
    }

    @Test
    void streamWithoutContentReportsEmptyAnswerAfterOneRetry() {
        for (int i = 0; i < 2; i++) {
            server.expect(requestTo(BASE_URL + "/chat/completions"))
                    .andRespond(withSuccess(streamBody("{\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}"),
                            MediaType.TEXT_EVENT_STREAM));
        }

        assertThatThrownBy(() -> model.chatStream(ChatRequest.of("你好"), CONFIG, delta -> { }))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("返回内容为空")
                .hasMessageContaining("已重试 1 次");
        server.verify();
    }

    @Test
    void streamRetriesEmptyContentOnceBeforeAnyDelta() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess(streamBody("{\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}"),
                        MediaType.TEXT_EVENT_STREAM));
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess(streamBody("{\"choices\":[{\"delta\":{\"content\":\"恢复\"}}]}"),
                        MediaType.TEXT_EVENT_STREAM));

        List<String> deltas = new ArrayList<>();
        ChatResult result = model.chatStream(ChatRequest.of("你好"), CONFIG, deltas::add);

        assertThat(deltas).containsExactly("恢复");
        assertThat(result.content()).isEqualTo("恢复");
        server.verify();
    }

    @Test
    void streamReportsUnauthorizedInsteadOfSilentEmpty() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> model.chatStream(ChatRequest.of("你好"), CONFIG, delta -> { }))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("HTTP 401");
        server.verify();
    }

    @Test
    void streamRetriesServerErrorBeforeAnyDelta() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess(streamBody("{\"choices\":[{\"delta\":{\"content\":\"恢复\"}}]}"),
                        MediaType.TEXT_EVENT_STREAM));

        List<String> deltas = new ArrayList<>();
        ChatResult result = model.chatStream(ChatRequest.of("你好"), CONFIG, deltas::add);

        assertThat(deltas).containsExactly("恢复");
        assertThat(result.streamed()).isTrue();
        server.verify();
    }

    @Test
    void parsesUsageFromNonStreamResponse() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess("""
                        {"model":"deepseek-chat","choices":[{"message":{"role":"assistant","content":"回答"}}],
                         "usage":{"prompt_tokens":12,"completion_tokens":5,"total_tokens":17}}
                        """, MediaType.APPLICATION_JSON));

        ChatResult result = model.chat(ChatRequest.of("你好"), CONFIG);

        assertThat(result.usage()).isNotNull();
        assertThat(result.usage().inputTokens()).isEqualTo(12);
        assertThat(result.usage().outputTokens()).isEqualTo(5);
        assertThat(result.usage().estimated()).isFalse();
        server.verify();
    }

    @Test
    void marksTotalOnlyUsageAsEstimated() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess(responseJson("deepseek-chat", "回答"), MediaType.APPLICATION_JSON));

        ChatResult result = model.chat(ChatRequest.of("你好"), CONFIG);

        assertThat(result.usage()).isNotNull();
        assertThat(result.usage().inputTokens()).isEqualTo(10);
        assertThat(result.usage().outputTokens()).isZero();
        assertThat(result.usage().estimated()).isTrue();
        server.verify();
    }

    @Test
    void streamRequestsUsageFrameAndParsesIt() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andExpect(content().string(containsString("\"stream\":true")))
                .andExpect(content().string(containsString("\"stream_options\":{\"include_usage\":true}")))
                .andRespond(withSuccess(streamBody(
                                "{\"choices\":[{\"delta\":{\"content\":\"数据链路层\"}}]}",
                                "{\"choices\":[],\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":4,\"total_tokens\":13}}"),
                        MediaType.TEXT_EVENT_STREAM));

        ChatResult result = model.chatStream(ChatRequest.of("数据链路层是什么"), CONFIG, delta -> { });

        assertThat(result.usage()).isNotNull();
        assertThat(result.usage().inputTokens()).isEqualTo(9);
        assertThat(result.usage().outputTokens()).isEqualTo(4);
        assertThat(result.usage().estimated()).isFalse();
        server.verify();
    }

    /** D103：请求级 maxTokens 覆盖全局默认 1024，给分析/出题这类长 JSON 输出留够额度。 */
    @Test
    void requestLevelMaxTokensOverridesGlobalDefault() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andExpect(content().string(containsString("\"max_tokens\":4000")))
                .andRespond(withSuccess(responseJson("deepseek-chat", "分析结果"),
                        MediaType.APPLICATION_JSON));

        ChatResult result = model.chat(
                new ChatRequest("系统提示", "分析一下", null, List.of(), 4000), CONFIG);

        assertThat(result.content()).isEqualTo("分析结果");
        server.verify();
    }

    /** D103：额度被思考过程吃光（finish_reason=length）不是瞬态故障，直接报原因且不白白重试。 */
    @Test
    void reportsExhaustedOutputBudgetWithoutRetry() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess("""
                        {"model":"deepseek-reasoner","choices":[{"index":0,
                         "message":{"role":"assistant","content":"","reasoning_content":"先核对每一条说法……"},
                         "finish_reason":"length"}]}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> model.chat(
                new ChatRequest("系统提示", "分析一下", null, List.of(), 4000), CONFIG))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("输出额度用尽")
                .hasMessageContaining("max_tokens=4000")
                .hasMessageContaining("思考过程已占满额度");
        server.verify();
    }

    /** D103：只回了思考过程、没有正文（部分推理模型 finish_reason 仍为 stop）也要给出可操作的提示。 */
    @Test
    void reportsReasoningOnlyResponseWithoutRetry() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess("""
                        {"model":"qwen-plus","choices":[{"index":0,
                         "message":{"role":"assistant","content":"","reasoning_content":"让我想想"},
                         "finish_reason":"stop"}]}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> model.chat(ChatRequest.of("分析一下"), CONFIG))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("只输出了思考过程")
                .hasMessageContaining("LLM_MAX_TOKENS");
        server.verify();
    }

    @Test
    void reportsContentFilterWithoutRetry() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess("""
                        {"model":"deepseek-chat","choices":[{"index":0,
                         "message":{"role":"assistant","content":""},"finish_reason":"content_filter"}]}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> model.chat(ChatRequest.of("你好"), CONFIG))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("安全策略拦截");
        server.verify();
    }

    @Test
    void streamReportsExhaustedOutputBudgetWithoutRetry() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess(streamBody(
                                "{\"choices\":[{\"delta\":{\"reasoning_content\":\"思考中\"}}]}",
                                "{\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}]}"),
                        MediaType.TEXT_EVENT_STREAM));

        assertThatThrownBy(() -> model.chatStream(
                new ChatRequest("系统提示", "分析一下", null, List.of(), 4000), CONFIG, delta -> { }))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("输出额度用尽")
                .hasMessageContaining("max_tokens=4000");
        server.verify();
    }

    private static String responseJson(String model, String content) {
        return "{\"id\":\"chatcmpl-1\",\"object\":\"chat.completion\",\"model\":\"" + model
                + "\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\""
                + content + "\"},\"finish_reason\":\"stop\"}],\"usage\":{\"total_tokens\":10}}";
    }

    private static String streamBody(String... payloads) {
        StringBuilder body = new StringBuilder();
        for (String payload : payloads) {
            body.append("data: ").append(payload).append("\n\n");
        }
        return body.append("data: [DONE]\n\n").toString();
    }

    private static LlmProperties properties(String baseUrl, String model, int maxAttempts) {
        return new LlmProperties("deepseek", baseUrl, model,
                0.3, 1024, 5000, maxAttempts, 10);
    }
}
