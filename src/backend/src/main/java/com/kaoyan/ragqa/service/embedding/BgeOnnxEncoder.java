package com.kaoyan.ragqa.service.embedding;

import ai.djl.huggingface.tokenizers.Encoding;
import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import com.kaoyan.ragqa.config.EmbeddingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * bge-small-zh-v1.5 的 ONNX 编码器：tokenize → 批量推理 → 取 CLS → L2 归一化。
 * 只在 LocalEmbeddingService 首次调用时创建，避免启动即吃 90MB 模型。
 */
class BgeOnnxEncoder implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(BgeOnnxEncoder.class);

    private static final String INPUT_IDS = "input_ids";
    private static final String ATTENTION_MASK = "attention_mask";
    private static final String TOKEN_TYPE_IDS = "token_type_ids";
    private static final String LAST_HIDDEN_STATE = "last_hidden_state";

    private final EmbeddingProperties properties;
    private final HuggingFaceTokenizer tokenizer;
    private final OrtSession session;
    private final boolean hasAttentionMask;
    private final boolean hasTokenTypeIds;
    private final String outputName;

    BgeOnnxEncoder(EmbeddingProperties properties) {
        this.properties = properties;
        Path modelPath = Path.of(properties.local().modelPath()).toAbsolutePath().normalize();
        Path tokenizerPath = Path.of(properties.local().tokenizerPath()).toAbsolutePath().normalize();
        if (!Files.isRegularFile(modelPath)) {
            throw new EmbeddingException("本地 Embedding 模型文件不存在: " + modelPath
                    + "；请先运行 scripts/download-embedding-model.ps1");
        }
        if (!Files.isRegularFile(tokenizerPath)) {
            throw new EmbeddingException("本地 Embedding tokenizer 文件不存在: " + tokenizerPath
                    + "；请先运行 scripts/download-embedding-model.ps1");
        }
        if (properties.local().intraOpThreads() < 1) {
            throw new EmbeddingException("app.embedding.local.intra-op-threads 必须 >= 1");
        }

        try {
            this.tokenizer = HuggingFaceTokenizer.builder()
                    .optTokenizerPath(tokenizerPath)
                    .optMaxLength(512)
                    .optTruncation(true)
                    .optPadding(false)
                    .optAddSpecialTokens(true)
                    .build();

            OrtSession.SessionOptions options = new OrtSession.SessionOptions();
            options.setIntraOpNumThreads(properties.local().intraOpThreads());
            this.session = OrtEnvironment.getEnvironment()
                    .createSession(modelPath.toString(), options);

            Set<String> inputNames = session.getInputNames();
            if (!inputNames.contains(INPUT_IDS)) {
                throw new EmbeddingException("本地 ONNX 模型缺少 input_ids 输入，实际输入: " + inputNames);
            }
            this.hasAttentionMask = inputNames.contains(ATTENTION_MASK);
            this.hasTokenTypeIds = inputNames.contains(TOKEN_TYPE_IDS);

            Set<String> outputNames = session.getOutputNames();
            this.outputName = outputNames.contains(LAST_HIDDEN_STATE)
                    ? LAST_HIDDEN_STATE
                    : outputNames.iterator().next();
            log.info("本地 Embedding 模型加载完成: model={}, tokenizer={}, 维度={}, 输入={}, 输出={}, 线程={}",
                    modelPath, tokenizerPath, properties.dimension(), inputNames, outputNames,
                    properties.local().intraOpThreads());
        }
        catch (IOException | OrtException e) {
            throw new EmbeddingException("本地 Embedding 模型加载失败: " + e.getMessage(), e);
        }
    }

    /**
     * 批量编码；返回顺序与入参一致，每个向量已做 L2 归一化。
     */
    float[][] encode(List<String> texts) {
        int batch = texts.size();
        Encoding[] encodings = tokenizer.batchEncode(texts);

        int maxLength = 0;
        for (Encoding encoding : encodings) {
            maxLength = Math.max(maxLength, encoding.getIds().length);
        }
        long[] ids = new long[batch * maxLength];
        long[] masks = new long[batch * maxLength];
        long[] types = new long[batch * maxLength];
        for (int i = 0; i < batch; i++) {
            long[] sourceIds = encodings[i].getIds();
            long[] sourceMasks = encodings[i].getAttentionMask();
            long[] sourceTypes = encodings[i].getTypeIds();
            System.arraycopy(sourceIds, 0, ids, i * maxLength, sourceIds.length);
            System.arraycopy(sourceMasks, 0, masks, i * maxLength, sourceMasks.length);
            System.arraycopy(sourceTypes, 0, types, i * maxLength, sourceTypes.length);
        }

        long[] shape = new long[] {batch, maxLength};
        try (OnnxTensor idsTensor = OnnxTensor.createTensor(
                     OrtEnvironment.getEnvironment(), LongBuffer.wrap(ids), shape);
             OnnxTensor maskTensor = OnnxTensor.createTensor(
                     OrtEnvironment.getEnvironment(), LongBuffer.wrap(masks), shape);
             OnnxTensor typeTensor = OnnxTensor.createTensor(
                     OrtEnvironment.getEnvironment(), LongBuffer.wrap(types), shape)) {

            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put(INPUT_IDS, idsTensor);
            if (hasAttentionMask) {
                inputs.put(ATTENTION_MASK, maskTensor);
            }
            if (hasTokenTypeIds) {
                inputs.put(TOKEN_TYPE_IDS, typeTensor);
            }

            try (OrtSession.Result result = session.run(inputs)) {
                OnnxValue value = result.get(outputName)
                        .orElseThrow(() -> new EmbeddingException("本地 ONNX 模型没有输出: " + outputName));
                if (!(value instanceof OnnxTensor outputTensor)) {
                    throw new EmbeddingException("本地 ONNX 模型输出不是张量: " + outputName);
                }
                long[] outputShape = outputTensor.getInfo().getShape();
                if (outputShape.length != 3) {
                    throw new EmbeddingException("本地 ONNX 模型输出形状应为 [batch, seq, hidden]，实际: "
                            + java.util.Arrays.toString(outputShape));
                }
                int sequenceLength = (int) outputShape[1];
                int hiddenSize = (int) outputShape[2];
                if (hiddenSize != properties.dimension()) {
                    throw new EmbeddingException("本地模型输出维度 " + hiddenSize
                            + " 与配置 " + properties.dimension() + " 不一致");
                }

                FloatBuffer buffer = outputTensor.getFloatBuffer();
                float[][] vectors = new float[batch][hiddenSize];
                for (int i = 0; i < batch; i++) {
                    float[] vector = new float[hiddenSize];
                    int offset = i * sequenceLength * hiddenSize;
                    for (int d = 0; d < hiddenSize; d++) {
                        vector[d] = buffer.get(offset + d);
                    }
                    normalize(vector);
                    vectors[i] = vector;
                }
                return vectors;
            }
        }
        catch (OrtException e) {
            throw new EmbeddingException("本地 Embedding 推理失败: " + e.getMessage(), e);
        }
    }

    private static void normalize(float[] vector) {
        double sum = 0;
        for (float value : vector) {
            sum += (double) value * value;
        }
        double norm = Math.sqrt(sum);
        if (norm == 0) {
            throw new EmbeddingException("本地模型返回零向量，无法归一化");
        }
        for (int i = 0; i < vector.length; i++) {
            vector[i] = (float) (vector[i] / norm);
        }
    }

    @Override
    public void close() {
        try {
            session.close();
        }
        catch (OrtException e) {
            log.warn("关闭本地 Embedding session 失败: {}", e.getMessage());
        }
        tokenizer.close();
    }
}
