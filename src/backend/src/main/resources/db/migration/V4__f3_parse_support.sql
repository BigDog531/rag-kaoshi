-- F3 解析支持：失败原因 + chunk 唯一索引
-- error_message 让 FAILED 状态可解释；解析成功后置 NULL

ALTER TABLE document ADD COLUMN error_message VARCHAR(1000);
COMMENT ON COLUMN document.error_message IS '最近一次解析失败的中文原因；解析成功后清空';

-- 数据层兜底：即使重复触发解析，也不会写出两份同序号块
CREATE UNIQUE INDEX uq_chunk_document_index ON chunk(document_id, chunk_index);
