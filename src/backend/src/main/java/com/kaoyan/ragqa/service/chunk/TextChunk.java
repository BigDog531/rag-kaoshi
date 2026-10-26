package com.kaoyan.ragqa.service.chunk;

/** 分块结果的检索单元：正文 + 标题路径；写入数据库时合并成 raw_text。 */
public record TextChunk(String headingPath, String text) {

    /** 标题路径作为前缀写入 rawText，不新增数据库列，F5/F7 检索与引用都能看到上下文。 */
    public String toRawText() {
        return headingPath.isEmpty() ? text : headingPath + "\n" + text;
    }
}
