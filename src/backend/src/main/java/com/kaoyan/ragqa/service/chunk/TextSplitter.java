package com.kaoyan.ragqa.service.chunk;

import java.util.List;

/** 分块器：只负责“文本 → 块”，无状态，可安全并发复用。 */
public interface TextSplitter {

    List<TextChunk> split(String text);
}
