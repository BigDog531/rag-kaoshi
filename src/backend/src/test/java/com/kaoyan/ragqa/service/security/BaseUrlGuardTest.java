package com.kaoyan.ragqa.service.security;

import com.kaoyan.ragqa.config.LlmSecurityProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SSRF 防护的核心用例：变形地址必须被归一化后拦住，公网地址放行。
 * 全部用字面量 IP，不依赖 DNS，离线也能跑。
 */
class BaseUrlGuardTest {

    private final BaseUrlGuard guard = new BaseUrlGuard(new LlmSecurityProperties(false));

    @Test
    void allowsPublicAddress() {
        assertThat(guard.validate("https://8.8.8.8/v1").getHost()).isEqualTo("8.8.8.8");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1/v1",
            "http://localhost/v1",
            "http://10.0.0.1/v1",
            "http://172.16.0.1/v1",
            "http://192.168.1.1/v1",
            "http://169.254.1.1/v1",
            "http://0.0.0.0/v1",
            "http://100.64.0.1/v1",
            "http://224.0.0.1/v1",
            "http://198.18.0.1/v1",
            "http://192.0.2.1/v1",
            "http://198.51.100.1/v1",
            "http://203.0.113.1/v1",
            "http://[::1]/v1",
            "http://[fe80::1]/v1",
            "http://[fd00::1]/v1",
            "http://[::ffff:127.0.0.1]/v1",
            "http://2130706433/v1",
            "http://0x7f000001/v1",
            "ftp://example.com/v1",
            "http://user:pass@8.8.8.8/v1",
            "http://8.8.8.8/v1?x=1",
            "http://8.8.8.8/v1#frag",
            "http:///v1",
            ""
    })
    void rejectsPrivateOrMalformedAddress(String baseUrl) {
        assertThatThrownBy(() -> guard.validate(baseUrl))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("模型接口地址");
    }

    @Test
    void allowsPrivateHostWhenExplicitlyEnabled() {
        BaseUrlGuard permissive = new BaseUrlGuard(new LlmSecurityProperties(true));

        assertThat(permissive.validate("http://localhost:11434/v1").getPort()).isEqualTo(11434);
    }
}
