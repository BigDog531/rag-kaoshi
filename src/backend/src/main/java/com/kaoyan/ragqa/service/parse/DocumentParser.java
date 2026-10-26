package com.kaoyan.ragqa.service.parse;

import java.nio.file.Path;

/**
 * 解析器：只负责“文件 → 文本”，不碰数据库、不改状态。
 * DocumentProcessingService 注入 List&lt;DocumentParser&gt; 按后缀选择，不需要额外的工厂类。
 */
public interface DocumentParser {

    /** extension 已转小写且不含点，例如 "md" / "pdf"。 */
    boolean supports(String extension);

    ParsedDocument parse(Path file);
}
