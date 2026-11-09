package com.kaoyan.ragqa.service.embedding;

import com.kaoyan.ragqa.config.EmbeddingProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * 本地 bge-small-zh-v1.5 真实推理测试：不 mock、不启动 Spring。
 * 模型是 90MB 的二进制，未下载时整类跳过；交付前必须先运行下载脚本。
 */
@Tag("real-model")
class LocalEmbeddingServiceTest {

    private static final Logger log = LoggerFactory.getLogger(LocalEmbeddingServiceTest.class);

    private static final Path MODEL = Path.of("../../data/models/bge-small-zh-v1.5/model.onnx")
            .toAbsolutePath().normalize();
    private static final Path TOKENIZER = Path.of("../../data/models/bge-small-zh-v1.5/tokenizer.json")
            .toAbsolutePath().normalize();

    private static LocalEmbeddingService service;

    @BeforeAll
    static void loadModel() {
        Assumptions.assumeTrue(Files.isRegularFile(MODEL) && Files.isRegularFile(TOKENIZER),
                "本地模型未下载，先运行 scripts/download-embedding-model.ps1");
        service = new LocalEmbeddingService(properties(MODEL.toString(), TOKENIZER.toString()));
    }

    @AfterAll
    static void closeModel() {
        if (service != null) {
            service.close();
        }
    }

    @Test
    void returns512DimensionVectorForChineseText() {
        float[] vector = service.embed("数据链路层负责相邻节点之间的数据传输");

        assertThat(service.dimension()).isEqualTo(512);
        assertThat(vector).hasSize(512);
    }

    @Test
    void normalizesToUnitLength() {
        float[] vector = service.embed("载波监听多路访问与碰撞检测");

        double norm = 0;
        for (float value : vector) {
            norm += (double) value * value;
        }
        assertThat(Math.sqrt(norm)).isCloseTo(1.0, within(1e-3));
    }

    @Test
    void isDeterministic() {
        float[] first = service.embed("以太网帧包含目的地址与源地址");
        float[] second = service.embed("以太网帧包含目的地址与源地址");

        assertThat(second).containsExactly(first);
    }

    @Test
    void separatesRelatedFromUnrelatedText() {
        float[] relatedA = service.embed("载波监听多路访问/碰撞检测（CSMA/CD）用于以太网共享信道的冲突检测");
        float[] relatedB = service.embed("CSMA/CD 协议通过边发送边监听来发现碰撞");
        float[] unrelated = service.embed("商业银行的利率市场化改革会影响存贷款定价");

        double relatedSimilarity = cosine(relatedA, relatedB);
        double unrelatedSimilarity = cosine(relatedA, unrelated);
        log.info("语义相似度: 相关句={}, 无关句={}", relatedSimilarity, unrelatedSimilarity);

        assertThat(relatedSimilarity).isGreaterThan(unrelatedSimilarity + 0.15);
    }

    @Test
    void batchMatchesSingleEmbedding() {
        List<String> texts = List.of(
                "数据链路层使用 MAC 地址标识网卡",
                "网络层负责路由与分组转发",
                "传输层提供端到端的可靠传输");

        List<float[]> batch = service.embedBatch(texts);

        assertThat(batch).hasSize(3);
        for (int i = 0; i < texts.size(); i++) {
            float[] single = service.embed(texts.get(i));
            assertThat(batch.get(i)).hasSize(512);
            for (int d = 0; d < 512; d++) {
                assertThat(batch.get(i)[d]).isCloseTo(single[d], within(1e-4f));
            }
        }
    }

    @Test
    void truncatesLongText() {
        String longText = "数据链路层负责相邻节点之间的数据传输。".repeat(100);

        float[] vector = service.embed(longText);

        assertThat(vector).hasSize(512);
    }

    @Test
    void rejectsBlankText() {
        assertThatThrownBy(() -> service.embed("   "))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageContaining("不能为空");
    }

    @Test
    void reportsMissingModelWithDownloadHint() {
        LocalEmbeddingService broken = new LocalEmbeddingService(
                properties("../../data/models/not-exists/model.onnx",
                        "../../data/models/not-exists/tokenizer.json"));

        assertThatThrownBy(() -> broken.embed("测试"))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageContaining("download-embedding-model.ps1");
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0;
        double normA = 0;
        double normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    private static EmbeddingProperties properties(String modelPath, String tokenizerPath) {
        return new EmbeddingProperties(
                "local",
                512,
                16,
                3,
                500,
                new EmbeddingProperties.Local(modelPath, tokenizerPath, 2),
                new EmbeddingProperties.Api("", "", "", 15000));
    }
}
