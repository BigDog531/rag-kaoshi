package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 出站地址安全开关。
 * 默认禁止私网/回环/链路本地地址，防止用户把 baseUrl 填成内网服务（SSRF）。
 * 本机跑 Ollama 这类真实需求，显式设 LLM_ALLOW_PRIVATE_HOSTS=true 放行，并自行承担风险。
 */
@ConfigurationProperties(prefix = "app.llm.security")
public record LlmSecurityProperties(boolean allowPrivateHosts) {
}
