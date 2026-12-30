package com.kaoyan.ragqa.service.llm;

import com.kaoyan.ragqa.config.LlmProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * OpenAI 兼容协议的通用实现：DeepSeek / 智谱 / 通义 / Kimi 等都照这个格式说话，
 * 换厂商只改 app.llm.base-url 与 model，不改代码。
 *
 * 两个刻意的设计：
 * 1. 配置随调用传入：API Key / 地址 / 模型都来自当前用户的 LlmConfig，不再读站点全局 Key。
 * 2. 重试边界：只有 429 / 5xx / 超时/IO 才重试；401 这类 4xx 重试没有意义，直接报错。
 *    D99 起「HTTP 200 但 choices 为空 / 正文为空」也视作可重试瞬态失败，最多再试 1 次
 *    （DeepSeek 偶发返回空内容，此前会直接抛错导致整批出题中断）。
 */
@Service
public class OpenAiCompatChatModel implements ChatModel {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatChatModel.class);
    private static final String CHAT_PATH = "/chat/completions";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 空内容只额外重试 1 次：既覆盖厂商偶发空响应，又不至于持续空响应时白耗时间和额度。 */
    private static final int EMPTY_CONTENT_MAX_RETRIES = 1;

    private final LlmProperties properties;
    private final RestClient.Builder clientBuilder;
    private volatile RestClient client;

    @Autowired
    public OpenAiCompatChatModel(LlmProperties properties) {
        this(properties, RestClient.builder().requestFactory(requestFactory(properties.timeoutMs())));
    }

    /**
     * 包内可见，供单测注入 MockRestServiceServer 绑定的 Builder。
     * 注意：测试用的 Builder 已经绑定了 mock 的 requestFactory，这里不能再覆盖，
     * 否则请求会真的发到网络。
     */
    OpenAiCompatChatModel(LlmProperties properties, RestClient.Builder clientBuilder) {
        this.properties = properties;
        this.clientBuilder = clientBuilder;
    }

    /**
     * 出站 HTTP 客户端：明确禁止跟随 3xx。
     * 否则一个恶意 baseUrl 可以先用公网域名通过校验，再 302 到 127.0.0.1:8080，
     * 把 SSRF 校验绕过去。
     */
    private static JdkClientHttpRequestFactory requestFactory(long timeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        return factory;
    }

    @Override
    public ChatResult chat(ChatRequest request, LlmConfig config) {
        validateRequest(request);
        validateConfig(config);
        log.info("大模型请求：provider={} model={} stream=false", config.provider(), config.model());

        return callWithRetry("调用大模型", () -> {
            ChatResponse response = client()
                    .post()
                    .uri(endpoint(config))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody(request, false, config))
                    .retrieve()
                    .onStatus(HttpStatusCode::is3xxRedirection, (req, res) -> {
                        throw new ChatException("模型接口返回重定向，已拒绝跟随（请检查 baseUrl）");
                    })
                    .body(ChatResponse.class);

            String content = firstContent(response);
            if (content == null || content.isBlank()) {
                throw blankContentFailure(response, request, config);
            }
            String model = response.model() == null || response.model().isBlank()
                    ? config.model() : response.model();
            return new ChatResult(content, model, false, toUsage(response.usage()));
        });
    }

    @Override
    public ChatResult chatStream(ChatRequest request, LlmConfig config, Consumer<String> onDelta) {
        validateRequest(request);
        validateConfig(config);
        if (onDelta == null) {
            throw new ChatException("流式回调不能为空");
        }
        log.info("大模型请求：provider={} model={} stream=true", config.provider(), config.model());

        StreamOutcome outcome = callWithRetry("调用大模型（流式）", () -> {
            StreamOutcome candidate = client()
                    .post()
                    .uri(endpoint(config))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody(request, true, config))
                    .exchange((httpRequest, response) -> {
                        // RestClient.exchange 不会自动套用默认的 4xx/5xx 抛错逻辑，
                        // 必须自己检查状态码；否则 401/500 会被当成“空回答”，重试也不会生效。
                        checkStatus(response.getStatusCode(), response.getStatusText(),
                                response.getHeaders(), response.getBody());
                        return readStream(response.getBody(), onDelta);
                    });
            // 正文为空说明 onDelta 一次都没被调用过，整段重试不会重复输出；
            // 但输出额度用尽/被安全拦截/只吐了思考过程，重试也没用，直接报可读原因（D103）。
            if (candidate.content().isBlank()) {
                throw blankContentFailure(candidate.finishReason(),
                        candidate.sawReasoning() ? "reasoning" : null, request, config);
            }
            return candidate;
        });

        return new ChatResult(outcome.content(), config.model(), true, outcome.usage());
    }

    @Override
    public boolean supportsStreaming() {
        return true;
    }

    private static String endpoint(LlmConfig config) {
        return trimTrailingSlash(config.baseUrl()) + CHAT_PATH;
    }

    /**
     * 逐行读 SSE：只认 data: 行，[DONE] 截止；忽略 role 首帧、空 delta、
     * 以及 DeepSeek reasoner 的 reasoning_content（思维链不展示给用户）。
     */
    private StreamOutcome readStream(java.io.InputStream body, Consumer<String> onDelta) throws IOException {
        StringBuilder aggregated = new StringBuilder();
        ChatUsage usage = null;
        String finishReason = null;
        boolean sawReasoning = false;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(body, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || line.startsWith(":")) {
                    continue;
                }
                if (!line.startsWith("data:")) {
                    continue;
                }
                String payload = line.substring("data:".length()).trim();
                if (payload.isEmpty()) {
                    continue;
                }
                if ("[DONE]".equals(payload)) {
                    break;
                }
                StreamChunk chunk;
                try {
                    chunk = JSON.readValue(payload, StreamChunk.class);
                }
                catch (JacksonException e) {
                    throw new ChatException("大模型流式返回格式无法解析：" + e.getOriginalMessage(), e);
                }
                // usage 帧通常没有 choices，只保留最后一个非空值
                ChatUsage chunkUsage = toUsage(chunk.usage());
                if (chunkUsage != null) {
                    usage = chunkUsage;
                }
                StreamChoice choice = firstChoice(chunk);
                if (choice == null) {
                    continue;
                }
                if (choice.finish_reason() != null && !choice.finish_reason().isBlank()) {
                    finishReason = choice.finish_reason();
                }
                if (choice.delta() != null && choice.delta().reasoning_content() != null
                        && !choice.delta().reasoning_content().isBlank()) {
                    sawReasoning = true;
                }
                String delta = choice.delta() == null ? null : choice.delta().content();
                if (delta == null || delta.isEmpty()) {
                    continue;
                }
                aggregated.append(delta);
                onDelta.accept(delta);
            }
        }
        return new StreamOutcome(aggregated.toString(), usage, finishReason, sawReasoning);
    }

    private static StreamChoice firstChoice(StreamChunk chunk) {
        if (chunk == null || chunk.choices() == null || chunk.choices().isEmpty()) {
            return null;
        }
        return chunk.choices().get(0);
    }

    /** 把 3xx/4xx/5xx 转成可识别的异常：3xx 明确拒绝，绝不跟随。 */
    private static void checkStatus(org.springframework.http.HttpStatusCode statusCode, String statusText,
                                    HttpHeaders headers, java.io.InputStream body) throws IOException {
        if (statusCode.is3xxRedirection()) {
            throw new ChatException("模型接口返回重定向，已拒绝跟随（请检查 baseUrl）");
        }
        if (!statusCode.isError()) {
            return;
        }
        byte[] errorBody;
        try (java.io.InputStream in = body) {
            errorBody = in.readAllBytes();
        }
        if (statusCode.is4xxClientError()) {
            throw HttpClientErrorException.create(statusCode, statusText, headers, errorBody, StandardCharsets.UTF_8);
        }
        throw HttpServerErrorException.create(statusCode, statusText, headers, errorBody, StandardCharsets.UTF_8);
    }

    private static String firstContent(ChatResponse response) {
        if (response == null || response.choices() == null || response.choices().isEmpty()) {
            return null;
        }
        Choice choice = response.choices().get(0);
        return choice == null || choice.message() == null ? null : choice.message().content();
    }

    /** 非流式空正文：把 finish_reason 与 reasoning_content 一起看清楚，再决定是重试还是直接报可读原因。 */
    private RuntimeException blankContentFailure(ChatResponse response,
                                                ChatRequest request, LlmConfig config) {
        Choice choice = response == null || response.choices() == null || response.choices().isEmpty()
                ? null : response.choices().get(0);
        String finishReason = choice == null ? null : choice.finish_reason();
        String reasoning = choice == null || choice.message() == null
                ? null : choice.message().reasoning_content();
        return blankContentFailure(finishReason, reasoning, request, config);
    }

    /**
     * D103：HTTP 200 但正文为空分三种情况处理——
     * 1) 输出额度用尽（finish_reason=length，含推理模型思考过程占满额度）：重试只会再等一轮，直接报原因与当前 max_tokens；
     * 2) 被厂商内容安全策略拦截（finish_reason=content_filter）：重试同样没有意义，直接报原因；
     * 3) 只有 reasoning_content、没有 content（部分推理模型不填 finish_reason）：直接提示换非推理模型或调大额度；
     * 其余（choices 为空、模型偶发空响应）才当瞬态失败，交给 callWithRetry 再试 1 次。
     */
    private RuntimeException blankContentFailure(String finishReason, String reasoningText,
                                                ChatRequest request, LlmConfig config) {
        int maxTokens = effectiveMaxTokens(request, config);
        boolean sawReasoning = reasoningText != null && !reasoningText.isBlank();
        if ("content_filter".equalsIgnoreCase(finishReason)) {
            return new ChatException("大模型返回内容为空：被厂商内容安全策略拦截（finish_reason=content_filter），"
                    + "请调整输入内容后再试");
        }
        if ("length".equalsIgnoreCase(finishReason)) {
            return new ChatException("大模型输出额度用尽，没能吐出正文（finish_reason=length，max_tokens="
                    + maxTokens + (sawReasoning ? "，思考过程已占满额度" : "")
                    + "）。请换用非推理模型（如 deepseek-chat），或调大 LLM_MAX_TOKENS 后重启后端再试");
        }
        if (sawReasoning) {
            return new ChatException("大模型只输出了思考过程、没有给出正文（推理型模型把额度花在了思考上，"
                    + "max_tokens=" + maxTokens + "）。请在「API 设置」换用非推理模型（如 deepseek-chat），"
                    + "或调大 LLM_MAX_TOKENS 后重启后端再试");
        }
        return new EmptyContentException();
    }

    /**
     * 单次请求的输出上限：请求级（分析/出题的长 JSON 预算）与全局配置取较大值，
     * 这样运维把 LLM_MAX_TOKENS 调大（如 8000 给推理模型）时对分析/出题也生效；
     * 请求没指定时用档案配置，再退回全局配置。
     */
    private int effectiveMaxTokens(ChatRequest request, LlmConfig config) {
        int fallback = config != null && config.maxTokens() != null
                ? config.maxTokens() : properties.maxTokens();
        if (request != null && request.maxTokens() != null) {
            return Math.max(request.maxTokens(), fallback);
        }
        return fallback;
    }

    private Map<String, Object> requestBody(ChatRequest request, boolean stream, LlmConfig config) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.model());

        List<Map<String, String>> messages = new ArrayList<>(2 + request.history().size());
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            messages.add(Map.of("role", "system", "content", request.systemPrompt().trim()));
        }
        // 多轮历史按时间升序插在 system 之后、当前问题之前；role 由 ChatTurn 构造期校验
        for (ChatTurn turn : request.history()) {
            messages.add(Map.of("role", turn.role(), "content", turn.content().trim()));
        }
        messages.add(Map.of("role", "user", "content", request.userPrompt().trim()));
        body.put("messages", messages);

        body.put("temperature", temperature(request, config));
        body.put("max_tokens", effectiveMaxTokens(request, config));
        body.put("stream", stream);
        if (stream) {
            // OpenAI 兼容厂商默认流式不返回 usage，显式要求最后一帧带用量
            body.put("stream_options", Map.of("include_usage", true));
        }
        return body;
    }

    private double temperature(ChatRequest request, LlmConfig config) {
        if (request.temperature() == null) {
            return config.temperature() == null ? properties.temperature() : config.temperature();
        }
        if (request.temperature() < 0.0 || request.temperature() > 2.0) {
            throw new ChatException("temperature 必须在 0..2 之间，当前为: " + request.temperature());
        }
        return request.temperature();
    }

    private void validateRequest(ChatRequest request) {
        if (request == null) {
            throw new ChatException("大模型请求不能为空");
        }
        if (request.userPrompt() == null || request.userPrompt().isBlank()) {
            throw new ChatException("提示语不能为空");
        }
    }

    /**
     * 重试包装：只对“可重试”的错误生效；4xx（429 除外）直接抛出可读原因。
     * 流式路径同样复用：拿响应状态码阶段失败时还没吐过任何字符，重试是安全的；
     * 一旦进入 readStream 就已经产生输出，不会走到这里。
     */
    private <T> T callWithRetry(String action, Supplier<T> call) {
        int emptyRetries = 0;
        for (int attempt = 1; ; attempt++) {
            try {
                return call.get();
            }
            catch (EmptyContentException e) {
                if (emptyRetries >= EMPTY_CONTENT_MAX_RETRIES) {
                    throw new ChatException("大模型返回内容为空（可能被安全策略拦截或模型未输出，已重试 "
                            + EMPTY_CONTENT_MAX_RETRIES + " 次）");
                }
                emptyRetries++;
                long delay = properties.backoffMs();
                log.warn("{}返回内容为空，{} ms 后重试第 {} 次", action, delay, emptyRetries);
                sleep(delay);
            }
            catch (RestClientException e) {
                boolean retryable = isRetryable(e);
                if (!retryable || attempt >= properties.maxAttempts()) {
                    throw new ChatException(describe(action, e, retryable ? properties.maxAttempts() : attempt), e);
                }
                long delay = properties.backoffMs() * attempt;
                log.warn("{}第 {} 次失败，{} ms 后重试: {}", action, attempt, delay, e.getMessage());
                sleep(delay);
            }
        }
    }

    /** 仅用于 callWithRetry 内部识别「HTTP 成功但没吐出正文」，不会逃逸到调用方。 */
    private static final class EmptyContentException extends RuntimeException {
        EmptyContentException() {
            super(null, null, false, false);
        }
    }

    /** RestClient 默认在 4xx/5xx 抛 RestClientException；只有 429 与 5xx/IO/超时值得重试。 */
    private static boolean isRetryable(RestClientException e) {
        Throwable current = e;
        while (current != null) {
            if (current instanceof HttpClientErrorException clientError) {
                return clientError.getStatusCode().value() == 429;
            }
            current = current.getCause();
        }
        return true;
    }

    private String describe(String action, RestClientException e, int attempts) {
        if (e instanceof HttpClientErrorException clientError) {
            int status = clientError.getStatusCode().value();
            String hint = switch (status) {
                case 401 -> "API Key 缺失或无效，请检查「API 设置」里你自己的 Key";
                case 402, 403 -> "Key 无权限或余额不足，请检查你的账号状态";
                case 404 -> "接口地址或模型名不正确，请检查「API 设置」里的 Base URL / Model";
                case 429 -> "被厂商限流，请稍后重试或降低并发";
                default -> "请检查请求参数与模型配置";
            };
            return "大模型接口返回 HTTP " + status + "：" + hint + "（" + excerpt(clientError) + "）";
        }
        return action + "失败（已尝试 " + attempts + " 次）：" + e.getMessage();
    }

    private static String excerpt(HttpClientErrorException e) {
        String body = e.getResponseBodyAsString();
        if (body == null || body.isBlank()) {
            return "无响应体";
        }
        String oneLine = body.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= 200 ? oneLine : oneLine.substring(0, 200) + "...";
    }

    /**
     * 单例客户端只负责超时/重试；baseUrl 随每次请求不同，
     * 因此不在 Builder 上设 baseUrl，而是给每次调用传绝对 URI。
     */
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

    private static void validateConfig(LlmConfig config) {
        if (config == null) {
            throw new ChatException("大模型配置不能为空，请先在「API 设置」配置你自己的 Key");
        }
        if (config.baseUrl() == null || config.baseUrl().isBlank()) {
            throw new ChatException("请先在「API 设置」填写接口地址（Base URL）");
        }
        if (!config.hasApiKey()) {
            throw new ChatException("请先在「API 设置」填写你自己的大模型 API Key");
        }
        if (config.model() == null || config.model().isBlank()) {
            throw new ChatException("请先在「API 设置」填写模型名（Model）");
        }
    }

    private static String trimTrailingSlash(String value) {
        String result = value;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ChatException("大模型调用被中断");
        }
    }

    /** 厂商返回的 token 用量；字段名保持 snake_case 与 OpenAI 协议一致。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Usage(Integer prompt_tokens, Integer completion_tokens, Integer total_tokens) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatResponse(String model, List<Choice> choices, Usage usage) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Choice(ChatMessage message, String finish_reason) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChatMessage(String role, String content, String reasoning_content) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StreamChunk(List<StreamChoice> choices, Usage usage) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StreamChoice(StreamDelta delta, String finish_reason) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StreamDelta(String role, String content, String reasoning_content) {
    }

    /** 流式聚合结果：内容 + 最后一帧 usage + 结束原因 + 是否出现过思考内容（D103 用于空正文归因）。 */
    private record StreamOutcome(String content, ChatUsage usage, String finishReason,
                                 boolean sawReasoning) {
    }

    /** 把协议里的 usage 转成内部结构；字段都缺失时返回 null，交给网关估算。 */
    private static ChatUsage toUsage(Usage usage) {
        if (usage == null) {
            return null;
        }
        Integer prompt = usage.prompt_tokens();
        Integer completion = usage.completion_tokens();
        Integer total = usage.total_tokens();
        if (prompt == null && completion == null) {
            // 厂商只给了 total 时无法拆分输入/输出，先整笔记到输入并标估算，避免记成 0
            return total == null ? null : new ChatUsage(total, 0, true);
        }
        int input = prompt != null ? prompt
                : (total != null && completion != null ? Math.max(0, total - completion) : 0);
        int output = completion != null ? completion
                : (total != null && prompt != null ? Math.max(0, total - prompt) : 0);
        return new ChatUsage(input, output, false);
    }
}
