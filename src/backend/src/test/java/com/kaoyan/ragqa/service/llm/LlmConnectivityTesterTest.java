package com.kaoyan.ragqa.service.llm;

import com.kaoyan.ragqa.config.LlmSecurityProperties;
import com.kaoyan.ragqa.service.security.BaseUrlGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * 保存档案前的探活：真实 HTTP 形状 + 常见失败的可读提示。
 * 全部走 MockRestServiceServer，不联网、不消耗真实额度。
 */
class LlmConnectivityTesterTest {

    private static final String BASE_URL = "https://llm.example.com/v1";

    private MockRestServiceServer server;
    private LlmConnectivityTester tester;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        tester = new LlmConnectivityTester(
                new BaseUrlGuard(new LlmSecurityProperties(true)), true, 5_000, builder);
    }

    @Test
    void sendsMinimalChatRequestAndPasses() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer sk-good"))
                .andExpect(content().string(containsString("\"model\":\"deepseek-chat\"")))
                .andExpect(content().string(containsString("\"max_tokens\":1")))
                .andExpect(content().string(containsString("\"stream\":false")))
                .andRespond(withSuccess(
                        "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"p\"}}]}",
                        MediaType.APPLICATION_JSON));

        assertThatCode(() -> tester.verify(BASE_URL, "sk-good", "deepseek-chat"))
                .doesNotThrowAnyException();
        server.verify();
    }

    @Test
    void reportsInvalidApiKey() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .body("{\"error\":{\"message\":\"Authentication Fails\"}}")
                        .contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> tester.verify(BASE_URL, "sk-bad", "deepseek-chat"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("API Key")
                .hasMessageContaining("401");
    }

    @Test
    void reportsWrongModelOrUrl() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).body("not found"));

        assertThatThrownBy(() -> tester.verify(BASE_URL, "sk-good", "no-such-model"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("模型名");
    }

    @Test
    void rejectsNonOpenAiResponse() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> tester.verify(BASE_URL, "sk-good", "deepseek-chat"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("choices");
    }

    @Test
    void reportsTimeout() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andRespond(withException(new SocketTimeoutException("request timed out")));

        assertThatThrownBy(() -> tester.verify(BASE_URL, "sk-good", "deepseek-chat"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("连接超时");
    }

    @Test
    void rejectsPrivateHostBeforeAnyRequest() {
        LlmConnectivityTester guarded = new LlmConnectivityTester(
                new BaseUrlGuard(new LlmSecurityProperties(false)), true, 5_000,
                RestClient.builder());

        assertThatThrownBy(() -> guarded.verify("http://127.0.0.1:11434/v1", "sk-good", "qwen"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("内网");
    }

    @Test
    void disabledSwitchSkipsNetwork() {
        LlmConnectivityTester disabled = new LlmConnectivityTester(
                new BaseUrlGuard(new LlmSecurityProperties(false)), false, 5_000,
                RestClient.builder());

        assertThatCode(() -> disabled.verify("http://127.0.0.1:11434/v1", "sk-x", "qwen"))
                .doesNotThrowAnyException();
    }
}
