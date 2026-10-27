package com.kaoyan.ragqa.service.embedding;

import java.util.List;

/**
 * 文字 → 向量的统一入口。F5 的向量入库与检索只依赖这个接口，
 * 不感知底层是本地 ONNX 还是远程 API。
 */
public interface EmbeddingService {

    /**
     * 单条文本 → 向量；空白文本抛 {@link EmbeddingException}。
     */
    float[] embed(String text);

    /**
     * 批量文本 → 向量；返回顺序与入参一致，空列表返回空列表。
     */
    List<float[]> embedBatch(List<String> texts);

    /**
     * 向量维度，必须与 chunk.embedding 列一致（当前为 512）。
     */
    int dimension();
}
