package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.config.RateLimitProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 限流过滤器纯单测：不启动 Spring、不连库，直接驱动 Filter 链。
 * 令牌桶是内存状态，每次用例新建 filter，避免用例间互相影响。
 */
class RateLimitFilterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void allowsUpToQuotaThenReturns429() throws Exception {
        RateLimitFilter filter = filter(true, 2, 1);

        assertThat(call(filter, "GET", "/api/knowledge-bases", "10.0.0.1").getStatus()).isEqualTo(200);
        assertThat(call(filter, "GET", "/api/knowledge-bases", "10.0.0.1").getStatus()).isEqualTo(200);

        MockHttpServletResponse rejected = call(filter, "GET", "/api/knowledge-bases", "10.0.0.1");
        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getHeader("Retry-After")).isEqualTo("60");
        assertThat(rejected.getContentAsString(StandardCharsets.UTF_8))
                .contains("\"code\":\"RATE_LIMITED\"")
                .contains("\"message\":\"请求过于频繁，请稍后再试\"");
    }

    @Test
    void differentIpsHaveIndependentBuckets() throws Exception {
        RateLimitFilter filter = filter(true, 1, 1);

        assertThat(call(filter, "GET", "/api/knowledge-bases", "10.0.0.1").getStatus()).isEqualTo(200);
        assertThat(call(filter, "GET", "/api/knowledge-bases", "10.0.0.1").getStatus()).isEqualTo(429);
        // 另一个 IP 不受影响，证明限流键取的是 X-Forwarded-For 而不是容器 IP
        assertThat(call(filter, "GET", "/api/knowledge-bases", "10.0.0.2").getStatus()).isEqualTo(200);
    }

    @Test
    void aiPathUsesSeparateQuota() throws Exception {
        RateLimitFilter filter = filter(true, 100, 1);

        assertThat(call(filter, "POST", "/api/knowledge-bases/1/chat", "10.0.0.3").getStatus()).isEqualTo(200);
        assertThat(call(filter, "POST", "/api/knowledge-bases/1/chat", "10.0.0.3").getStatus()).isEqualTo(429);
        // 普通桶还有额度，说明两个桶互不占用
        assertThat(call(filter, "GET", "/api/knowledge-bases", "10.0.0.3").getStatus()).isEqualTo(200);
    }

    @Test
    void quizGenerateUsesAiBucketButPollingDoesNot() throws Exception {
        RateLimitFilter filter = filter(true, 100, 1);

        assertThat(call(filter, "POST", "/api/quiz/generate", "10.0.0.6").getStatus()).isEqualTo(200);
        assertThat(call(filter, "POST", "/api/quiz/generate", "10.0.0.6").getStatus()).isEqualTo(429);
        // 轮询只是读任务状态，不烧模型，走普通桶
        assertThat(call(filter, "GET", "/api/quiz/generate/1", "10.0.0.6").getStatus()).isEqualTo(200);
        assertThat(call(filter, "GET", "/api/quiz/practice", "10.0.0.6").getStatus()).isEqualTo(200);
    }

    @Test
    void analysisUsesAiBucketButSplitAndConfirmDoNot() throws Exception {
        RateLimitFilter filter = filter(true, 100, 1);

        assertThat(call(filter, "POST", "/api/analysis", "10.0.0.7").getStatus()).isEqualTo(200);
        assertThat(call(filter, "POST", "/api/analysis", "10.0.0.7").getStatus()).isEqualTo(429);
        // 拆分与确认不烧模型，走普通桶
        assertThat(call(filter, "POST", "/api/analysis/split", "10.0.0.7").getStatus()).isEqualTo(200);
        assertThat(call(filter, "POST", "/api/analysis/1/confirm", "10.0.0.7").getStatus()).isEqualTo(200);
    }

    @Test
    void disabledAllowsEverything() throws Exception {
        RateLimitFilter filter = filter(false, 1, 1);

        for (int i = 0; i < 5; i++) {
            assertThat(call(filter, "GET", "/api/knowledge-bases", "10.0.0.4").getStatus()).isEqualTo(200);
        }
    }

    @Test
    void nonApiPathsAreNotLimited() throws Exception {
        RateLimitFilter filter = filter(true, 1, 1);

        for (int i = 0; i < 5; i++) {
            assertThat(call(filter, "GET", "/index.html", "10.0.0.5").getStatus()).isEqualTo(200);
        }
    }

    private static RateLimitFilter filter(boolean enabled, int normalPerMinute, int aiPerMinute) {
        return new RateLimitFilter(
                new RateLimitProperties(enabled, normalPerMinute, aiPerMinute, 1000, 1000), JSON);
    }

    private static MockHttpServletResponse call(
            RateLimitFilter filter, String method, String uri, String ip) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.addHeader("X-Forwarded-For", ip);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> {
        });
        return response;
    }
}
