-- F5 向量入库与检索：为 chunk.embedding 建 HNSW 余弦索引
-- 选 HNSW + vector_cosine_ops：与 bge 向量 L2 归一化后的余弦排序一致，增量插入稳定；
-- partial index 只索引已入库（embedding IS NOT NULL）的块，减少索引体积。
-- 参数 m=16 / ef_construction=64 为 pgvector 默认值，F10 压测再调。
CREATE INDEX idx_chunk_embedding_hnsw
    ON chunk USING hnsw (embedding vector_cosine_ops)
    WITH (m = 16, ef_construction = 64)
    WHERE embedding IS NOT NULL;
