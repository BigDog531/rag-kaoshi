package com.kaoyan.ragqa.service.parse;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** MD / TXT 共用：只支持 UTF-8，其它编码明确失败，不猜编码。 */
final class Utf8TextReader {

    private Utf8TextReader() {
    }

    static String read(Path file) {
        try {
            return TextNormalizer.normalizeLineEndings(Files.readString(file, StandardCharsets.UTF_8));
        } catch (MalformedInputException e) {
            throw new DocumentParseException("文件不是 UTF-8 编码，无法解析", e);
        } catch (IOException e) {
            throw new DocumentParseException("文件读取失败", e);
        }
    }
}
