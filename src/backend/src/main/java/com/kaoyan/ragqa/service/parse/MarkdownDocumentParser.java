package com.kaoyan.ragqa.service.parse;

import org.springframework.stereotype.Component;

import java.nio.file.Path;

/** Markdown 解析：读取 UTF-8 文本，结构识别交给 MarkdownTextSplitter。 */
@Component
public class MarkdownDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String extension) {
        return "md".equals(extension);
    }

    @Override
    public ParsedDocument parse(Path file) {
        return new ParsedDocument(Utf8TextReader.read(file), DocumentType.MARKDOWN);
    }
}
