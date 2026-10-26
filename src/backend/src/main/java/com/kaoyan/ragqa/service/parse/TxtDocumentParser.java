package com.kaoyan.ragqa.service.parse;

import org.springframework.stereotype.Component;

import java.nio.file.Path;

/** TXT 解析：UTF-8 纯文本，分块按段落处理。 */
@Component
public class TxtDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String extension) {
        return "txt".equals(extension);
    }

    @Override
    public ParsedDocument parse(Path file) {
        return new ParsedDocument(Utf8TextReader.read(file), DocumentType.TEXT);
    }
}
