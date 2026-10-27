package com.kaoyan.ragqa.service.embedding;

import com.kaoyan.ragqa.config.EmbeddingProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * API 兜底实现的单元测试：用 MockRestServiceServer 校验真实 HTTP 形状，
 * 不访问外网、不需要真实 api-key。
 */
class ApiEmbeddingServiceTest {

    private static final String BASE_URL = "http://api.test/v1";

    private MockRestServiceServer server;
    private ApiEmbeddingService service;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        service = new ApiEmbeddingService(properties(BASE_URL, "test-key", "bge-test", 3, 1), builder.build());
    }

    @Test
    void sendsOpenAiCompatibleRequestAndReturns512Dimension() {
        server.expect(requestTo(BASE_URL + "/embeddings"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-key"))
                .andExpect(content().string(containsString("\"model\":\"bge-test\"")))
                .andExpect(content().string(containsString("第一段")))
                .andRespond(withSuccess(
                        responseJson(new int[] {0, 1}, new float[][] {vector(512, 0.1f), vector(512, 0.2f)}),
                        MediaType.APPLICATION_JSON));

        List<float[]> vectors = service.embedBatch(List.of("第一段", "第二段"));

        assertThat(vectors).hasSize(2);
        assertThat(vectors).allSatisfy(vector -> assertThat(vector).hasSize(512));
        server.verify();
    }

    @Test
    void preservesRequestOrderWhenApiReturnsShuffledIndexes() {
        server.expect(requestTo(BASE_URL + "/embeddings"))
                .andRespond(withSuccess(
                        responseJson(new int[] {1, 0}, new float[][] {vector(512, 0.2f), vector(512, 0.1f)}),
                        MediaType.APPLICATION_JSON));

        List<float[]> vectors = service.embedBatch(List.of("第一段", "第二段"));

        assertThat(vectors.get(0)[0]).isEqualTo(0.1f);
        assertThat(vectors.get(1)[0]).isEqualTo(0.2f);
        server.verify();
    }

    @Test
    void retriesAfterRateLimit() {
        server.expect(requestTo(BASE_URL + "/embeddings"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo(BASE_URL + "/embeddings"))
                .andRespond(withSuccess(
                        responseJson(new int[] {0}, new float[][] {vector(512, 0.1f)}),
                        MediaType.APPLICATION_JSON));

        float[] vector = service.embed("第一段");

        assertThat(vector).hasSize(512);
        server.verify();
    }

    @Test
    void failsAfterMaxAttempts() {
        for (int i = 0; i < 3; i++) {
            server.expect(requestTo(BASE_URL + "/embeddings"))
                    .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        }

        assertThatThrownBy(() -> service.embed("第一段"))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageContaining("已重试 3 次");
        server.verify();
    }

    @Test
    void rejectsDimensionMismatch() {
        server.expect(requestTo(BASE_URL + "/embeddings"))
                .andRespond(withSuccess(
                        responseJson(new int[] {0}, new float[][] {vector(3, 0.1f)}),
                        MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> service.embed("第一段"))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageContaining("期望 512");
        server.verify();
    }

    @Test
    void rejectsBlankTextWithoutHttpCall() {
        assertThatThrownBy(() -> service.embed("   "))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageContaining("不能为空");

        server.verify();
    }

    @Test
    void requiresApiConfigWhenProviderIsApi() {
        assertThatThrownBy(() -> new ApiEmbeddingService(properties("", "test-key", "bge-test", 3, 1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("EMBEDDING_API_BASE_URL");
        assertThatThrownBy(() -> new ApiEmbeddingService(properties(BASE_URL, "", "bge-test", 3, 1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("EMBEDDING_API_KEY");
        assertThatThrownBy(() -> new ApiEmbeddingService(properties(BASE_URL, "test-key", "", 3, 1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("EMBEDDING_API_MODEL");
    }

    private static String responseJson(int[] indexes, float[][] vectors) {
        StringBuilder json = new StringBuilder("{\"object\":\"list\",\"data\":[");
        for (int i = 0; i < indexes.length; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"object\":\"embedding\",\"index\":").append(indexes[i]).append(",\"embedding\":[");
            float[] vector = vectors[i];
            for (int d = 0; d < vector.length; d++) {
                if (d > 0) {
                    json.append(',');
                }
                json.append(vector[d]);
            }
            json.append("]}");
        }
        return json.append("],\"usage\":{\"prompt_tokens\":1}}").toString();
    }

    private static float[] vector(int dimension, float value) {
        float[] vector = new float[dimension];
        java.util.Arrays.fill(vector, value);
        return vector;
    }

    private static EmbeddingProperties properties(
            String baseUrl, String apiKey, String model, int maxAttempts, long backoffMs) {
        return new EmbeddingProperties(
                "api",
                512,
                16,
                maxAttempts,
                backoffMs,
                new EmbeddingProperties.Local("", "", 2),
                new EmbeddingProperties.Api(baseUrl, apiKey, model, 5000));
    }
}
