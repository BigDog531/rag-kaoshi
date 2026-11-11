package com.kaoyan.ragqa.service.llm;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.kaoyan.ragqa.service.security.BaseUrlGuard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模型档案连通性测试：保存档案前真实打一次最小请求，配错了当场返回原因，
 * 而不是等用户去聊天页才炸。
 *
 * 刻意不复用 {@link OpenAiCompatChatModel}：
 * 1. 那里带 3 次重试与 60s 超时，保存按钮会卡很久；
 * 2. 这里只要一个 8s 内、最多 1 token 的探活请求，失败信息越短越好。
 * 3. 请求前重新过一遍 SSRF 校验，和真正调用保持同一套防线。
 */
@Component
public class LlmConnectivityTester {

    private static final String CHAT_PATH = "/chat/completions";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BaseUrlGuard guard;
    private final boolean enabled;
    private final long timeoutMs;
    private final RestClient.Builder clientBuilder;
    private volatile RestClient client;

    @Autowired
    public LlmConnectivityTester(BaseUrlGuard guard,
                                 @Value("${app.llm.connectivity-check-enabled:true}") boolean enabled,
                                 @Value("${app.llm.connectivity-timeout-ms:8000}") long timeoutMs) {
        this(guard, enabled, timeoutMs,
                RestClient.builder().requestFactory(requestFactory(timeoutMs)));
    }

    /** 包内可见，供单测注入 MockRestServiceServer 绑定的 Builder。 */
    LlmConnectivityTester(BaseUrlGuard guard, boolean enabled, long timeoutMs,
                          RestClient.Builder clientBuilder) {
        this.guard = guard;
        this.enabled = enabled;
        this.timeoutMs = timeoutMs;
        this.clientBuilder = clientBuilder;
    }

    /**
     * 校验失败抛 400 并带可读原因；成功静默返回。
     * 开关只为测试而设：生产默认开启，集成测试关掉避免真联网。
     */
    public void verify(String baseUrl, String apiKey, String model) {
        if (!enabled) {
            return;
        }
        guard.validate(baseUrl);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(Map.of("role", "user", "content", "ping")));
        body.put("max_tokens", 1);
        body.put("temperature", 0);
        body.put("stream", false);
        try {
            PingResponse response = client()
                    .post()
                    .uri(trimTrailingSlash(baseUrl) + CHAT_PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .onStatus(HttpStatusCode::is3xxRedirection, (request, res) -> {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "模型连通性测试失败：接口返回重定向，已拒绝跟随（请检查 Base URL）");
                    })
                    .body(PingResponse.class);
            if (response == null || response.choices() == null || response.choices().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "模型连通性测试失败：接口有响应但不是 OpenAI 兼容格式（缺少 choices）");
            }
        }
        catch (HttpClientErrorException e) {
            throw failure(clientErrorHint(e.getStatusCode().value(), bodyExcerpt(e)));
        }
        catch (HttpServerErrorException e) {
            throw failure("厂商服务端错误（HTTP " + e.getStatusCode().value() + "），请稍后再试");
        }
        catch (ResourceAccessException e) {
            throw failure(networkHint(e));
        }
        catch (RestClientException e) {
            throw failure("无法连接模型接口：" + safeMessage(e));
        }
    }

    private static ResponseStatusException failure(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "模型连通性测试失败：" + reason);
    }

    private static String clientErrorHint(int status, String excerpt) {
        String hint = switch (status) {
            case 400 -> "请求被拒绝，请检查 Base URL 与模型名是否正确";
            case 401 -> "API Key 无效或已过期，请检查 Key 是否复制完整";
            case 402, 403 -> "Key 无权限或余额不足，请检查账号状态";
            case 404 -> "接口地址或模型名不正确，请检查 Base URL / Model";
            case 429 -> "被厂商限流，请稍后再试";
            default -> "请检查请求参数与模型配置";
        };
        return hint + "（HTTP " + status + "：" + excerpt + "）";
    }

    private String networkHint(ResourceAccessException e) {
        String message = safeMessage(e).toLowerCase();
        if (message.contains("timed out") || message.contains("timeout")) {
            return "连接超时（" + timeoutMs + " ms），请检查 Base URL 是否可达";
        }
        if (message.contains("unknown host") || message.contains("name or service not known")) {
            return "域名无法解析，请检查 Base URL";
        }
        return "网络不可达：" + safeMessage(e);
    }

    private static String bodyExcerpt(HttpClientErrorException e) {
        String body = e.getResponseBodyAsString();
        if (body == null || body.isBlank()) {
            return "无响应体";
        }
        String oneLine = body.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= 160 ? oneLine : oneLine.substring(0, 160) + "...";
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) {
            return error.getClass().getSimpleName();
        }
        return message;
    }

    private static String trimTrailingSlash(String value) {
        String result = value;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static JdkClientHttpRequestFactory requestFactory(long timeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        return factory;
    }

    private RestClient client() {
        RestClient current = client;
        if (current == null) {
            synchronized (this) {
                current = client;
                if (current == null) {
                    current = clientBuilder.build();
                    client = current;
                }
            }
        }
        return current;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PingResponse(List<Object> choices) {
    }
}
