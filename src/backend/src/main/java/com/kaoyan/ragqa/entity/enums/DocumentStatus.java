package com.kaoyan.ragqa.entity.enums;

/**
 * 文档状态机：
 *   PENDING  - 已上传待解析
 *   PARSING  - 解析中
 *   CHUNKED  - 已分块
 *   INDEXED  - 向量已入库
 *   FAILED   - 处理失败
 *
 * 用 @Enumerated(EnumType.STRING) 存名字而非序号，避免未来在中间插值导致数据错乱。
 */
public enum DocumentStatus {
    PENDING,
    PARSING,
    CHUNKED,
    INDEXED,
    FAILED;

    /** 允许进入解析的状态：除 PARSING 外都可重跑全链路；F5 起 INDEXED 也支持重解析（会重建块与向量）。 */
    public boolean isParsable() {
        return this != PARSING;
    }
}
