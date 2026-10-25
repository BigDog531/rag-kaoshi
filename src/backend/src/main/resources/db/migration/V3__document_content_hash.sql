-- F2 补充：按文件内容 SHA-256 去重
-- content_hash 允许 NULL：历史数据/直接构造的测试数据可能没有哈希；
-- PostgreSQL 唯一索引不约束 NULL，故不影响已有行。
ALTER TABLE document ADD COLUMN content_hash VARCHAR(64);
COMMENT ON COLUMN document.content_hash IS '文件内容 SHA-256（十六进制小写），用于同一知识库内去重';

-- 同一知识库内内容相同视为同一文档；不同知识库允许各自保存同一份资料
CREATE UNIQUE INDEX uq_document_kb_content_hash
    ON document(knowledge_base_id, content_hash);
