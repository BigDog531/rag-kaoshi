package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.config.RateLimitProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 限流过滤器纯单测：不启动 Spring、不连库，直接驱动 Filter 链。
 * 令牌桶是内存状态，每次用例新建 filter，避免用例间互相影响。
 *
 * <p>默认模拟 Compose 场景：直连来源是可信代理（nginx 容器 172.18.0.2），
 * X-Forwarded-For 右端是 nginx 追加的真实客户端地址。</p>
 */
class RateLimitFilterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TRUSTED_PROXY = "172.18.0.2";
    private static final List<String> DEFAULT_TRUSTED = List.of("172.16.0.0/12");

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
        // 经可信代理转发时，按 X-Forwarded-For 右端的真实客户端分桶，而不是共享 nginx 的桶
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

    @Test
    void forwardedForIsIgnoredWhenDirectPeerIsNotTrustedProxy() throws Exception {
        RateLimitFilter filter = filter(true, 1, 1);
        // 直连来源是公网地址（不是可信代理）：伪造不同的 X-Forwarded-For 也共享同一个桶
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", "203.0.113.10", "10.0.0.1").getStatus())
                .isEqualTo(200);
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", "203.0.113.10", "10.0.0.2").getStatus())
                .isEqualTo(429);
    }

    @Test
    void spoofedLeftmostSegmentDoesNotBypassLimitBehindTrustedProxy() throws Exception {
        RateLimitFilter filter = filter(true, 1, 1);
        // 客户端自己塞的伪造段在最左，nginx 追加的真实客户端 10.0.0.9 在最右
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", TRUSTED_PROXY, "1.1.1.1, 10.0.0.9").getStatus())
                .isEqualTo(200);
        // 换一个伪造前缀，真实客户端没变 → 仍然命中同一个桶
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", TRUSTED_PROXY, "2.2.2.2, 10.0.0.9").getStatus())
                .isEqualTo(429);
        // 真实客户端换了 → 独立新桶
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", TRUSTED_PROXY, "3.3.3.3, 10.0.0.10").getStatus())
                .isEqualTo(200);
    }

    @Test
    void multiProxyChainSkipsTrustedHopsFromRight() throws Exception {
        RateLimitFilter filter = filter(true, 1, 1, List.of("172.16.0.0/12", "10.0.0.0/8"));
        // 链路：客户端 9.9.9.9 → 可信代理 10.1.2.3 → 可信代理 10.0.0.7 → nginx 172.18.0.2
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", TRUSTED_PROXY,
                "8.8.8.8, 9.9.9.9, 10.1.2.3, 10.0.0.7").getStatus()).isEqualTo(200);
        // 左侧伪造段变化不影响真实客户端 9.9.9.9 的桶
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", TRUSTED_PROXY,
                "7.7.7.7, 9.9.9.9, 10.1.2.3, 10.0.0.7").getStatus()).isEqualTo(429);
    }

    @Test
    void emptyTrustedProxiesMeansHeaderNeverTrusted() throws Exception {
        RateLimitFilter filter = filter(true, 1, 1, List.of());
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", TRUSTED_PROXY, "10.0.0.1").getStatus())
                .isEqualTo(200);
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", TRUSTED_PROXY, "10.0.0.2").getStatus())
                .isEqualTo(429);
    }

    @Test
    void ipv6TrustedProxyAndClientAreSupported() throws Exception {
        RateLimitFilter filter = filter(true, 1, 1, List.of("::1/128"));
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", "0:0:0:0:0:0:0:1", "2001:db8::1").getStatus())
                .isEqualTo(200);
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", "0:0:0:0:0:0:0:1", "2001:db8::1").getStatus())
                .isEqualTo(429);
        assertThat(callFrom(filter, "GET", "/api/knowledge-bases", "0:0:0:0:0:0:0:1", "2001:db8::2").getStatus())
                .isEqualTo(200);
    }

    @Test
    void invalidTrustedProxyConfigFailsFast() {
        RateLimitProperties properties =
                new RateLimitProperties(true, 1, 1, 1, 1000, List.of("not-an-ip"));
        assertThatThrownBy(() -> new RateLimitFilter(properties, JSON))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("可信代理");
    }

    private static RateLimitFilter filter(boolean enabled, int normalPerMinute, int aiPerMinute) {
        return filter(enabled, normalPerMinute, aiPerMinute, DEFAULT_TRUSTED);
    }

    private static RateLimitFilter filter(
            boolean enabled, int normalPerMinute, int aiPerMinute, List<String> trustedProxies) {
        return new RateLimitFilter(
                new RateLimitProperties(enabled, normalPerMinute, aiPerMinute, 1000, 1000, trustedProxies), JSON);
    }

    /** 模拟经 nginx 转发的请求：直连来源是可信代理，X-Forwarded-For 右端是真实客户端。 */
    private static MockHttpServletResponse call(
            RateLimitFilter filter, String method, String uri, String clientIp) throws Exception {
        return callFrom(filter, method, uri, TRUSTED_PROXY, clientIp);
    }

    private static MockHttpServletResponse callFrom(
            RateLimitFilter filter, String method, String uri, String remoteAddr, String forwardedFor)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRemoteAddr(remoteAddr);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> {
        });
        return response;
    }
}
