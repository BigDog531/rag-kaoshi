package com.kaoyan.ragqa.service.embedding;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.kaoyan.ragqa.config.EmbeddingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * OpenAI 兼容 /embeddings 接口的兜底实现：只在 provider=api 时创建。
 * 不走自动降级——本地失败不会悄悄切到这里，避免说不清当前用的哪条路线。
 */
@Service
@ConditionalOnProperty(prefix = "app.embedding", name = "provider", havingValue = "api")
public class ApiEmbeddingService implements EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(ApiEmbeddingService.class);

    private final EmbeddingProperties properties;
    private final RestClient client;

    @org.springframework.beans.factory.annotation.Autowired
    public ApiEmbeddingService(EmbeddingProperties properties) {
        this(properties, buildClient(properties));
    }

    /** 包内可见，供单测注入 MockRestServiceServer 绑定的 RestClient。 */
    ApiEmbeddingService(EmbeddingProperties properties, RestClient client) {
        validateConfig(properties);
        this.properties = properties;
        this.client = client;
    }

    @Override
    public float[] embed(String text) {
        if (text == null || text.isBlank()) {
            throw new EmbeddingException("Embedding 输入文本不能为空");
        }
        return embedBatch(List.of(text)).get(0);
    }

    @Override
    public List<float[]> embedBatch(List<String> texts) {
        validateTexts(texts);
        if (texts.isEmpty()) {
            return List.of();
        }

        List<float[]> vectors = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += properties.batchSize()) {
            int to = Math.min(from + properties.batchSize(), texts.size());
            vectors.addAll(callWithRetry(texts.subList(from, to)));
        }
        return vectors;
    }

    @Override
    public int dimension() {
        return properties.dimension();
    }

    private List<float[]> callWithRetry(List<String> texts) {
        for (int attempt = 1; ; attempt++) {
            try {
                return call(texts);
            }
            catch (RestClientException e) {
                if (attempt >= properties.maxAttempts()) {
                    throw new EmbeddingException(
                            "Embedding API 调用失败（已重试 " + properties.maxAttempts() + " 次）："
                                    + e.getMessage(), e);
                }
                long delay = properties.backoffMs() * attempt;
                log.warn("Embedding API 第 {} 次调用失败，{} ms 后重试: {}", attempt, delay, e.getMessage());
                sleep(delay);
            }
        }
    }

    private List<float[]> call(List<String> texts) {
        EmbeddingResponse response = client.post()
                .uri("/embeddings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.api().apiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(java.util.Map.of("model", properties.api().model(), "input", texts))
                .retrieve()
                .body(EmbeddingResponse.class);

        if (response == null || response.data() == null) {
            throw new EmbeddingException("Embedding API 返回为空");
        }
        List<Item> items = new ArrayList<>(response.data());
        if (items.size() != texts.size()) {
            throw new EmbeddingException("Embedding API 返回条数与请求不一致：请求 "
                    + texts.size() + " 条，返回 " + items.size() + " 条");
        }
        if (items.stream().allMatch(item -> item.index() != null)) {
            items.sort(Comparator.comparingInt(Item::index));
        }

        List<float[]> vectors = new ArrayList<>(items.size());
        for (Item item : items) {
            float[] embedding = item.embedding();
            if (embedding == null || embedding.length != properties.dimension()) {
                throw new EmbeddingException("Embedding API 返回维度不匹配：期望 "
                        + properties.dimension() + "，实际 "
                        + (embedding == null ? "null" : embedding.length));
            }
            vectors.add(embedding);
        }
        return vectors;
    }

    private void validateTexts(List<String> texts) {
        if (texts == null) {
            throw new EmbeddingException("Embedding 输入列表不能为空");
        }
        for (int i = 0; i < texts.size(); i++) {
            String text = texts.get(i);
            if (text == null || text.isBlank()) {
                throw new EmbeddingException("Embedding 输入文本不能为空（第 " + (i + 1) + " 条）");
            }
        }
    }

    private static RestClient buildClient(EmbeddingProperties properties) {
        validateConfig(properties);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.api().timeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(properties.api().timeoutMs()));
        return RestClient.builder()
                .baseUrl(trimTrailingSlash(properties.api().baseUrl()))
                .requestFactory(factory)
                .build();
    }

    private static void validateConfig(EmbeddingProperties properties) {
        if (isBlank(properties.api().baseUrl())) {
            throw new IllegalStateException(
                    "启用 API Embedding 时必须配置 EMBEDDING_API_BASE_URL");
        }
        if (isBlank(properties.api().apiKey())) {
            throw new IllegalStateException(
                    "启用 API Embedding 时必须配置 EMBEDDING_API_KEY");
        }
        if (isBlank(properties.api().model())) {
            throw new IllegalStateException(
                    "启用 API Embedding 时必须配置 EMBEDDING_API_MODEL");
        }
        if (properties.api().timeoutMs() < 1) {
            throw new IllegalStateException("app.embedding.api.timeout-ms 必须 >= 1");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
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
            throw new EmbeddingException("Embedding 调用被中断");
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EmbeddingResponse(List<Item> data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Item(Integer index, float[] embedding) {
    }
}
