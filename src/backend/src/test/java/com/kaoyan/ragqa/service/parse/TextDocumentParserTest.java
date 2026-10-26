package com.kaoyan.ragqa.service.parse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** MD / TXT 解析：UTF-8 读取、BOM 处理、非 UTF-8 明确失败。 */
class TextDocumentParserTest {

    @TempDir
    Path tempDir;

    private final MarkdownDocumentParser markdownParser = new MarkdownDocumentParser();
    private final TxtDocumentParser txtParser = new TxtDocumentParser();

    @Test
    void readsUtf8Markdown() throws IOException {
        Path file = tempDir.resolve("notes.md");
        Files.writeString(file, "# 数据链路层\nCSMA/CD 协议。", StandardCharsets.UTF_8);

        ParsedDocument parsed = markdownParser.parse(file);

        assertThat(parsed.type()).isEqualTo(DocumentType.MARKDOWN);
        assertThat(parsed.text()).isEqualTo("# 数据链路层\nCSMA/CD 协议。");
    }

    @Test
    void readsUtf8Txt() throws IOException {
        Path file = tempDir.resolve("notes.txt");
        Files.writeString(file, "第一段。\n\n第二段。", StandardCharsets.UTF_8);

        ParsedDocument parsed = txtParser.parse(file);

        assertThat(parsed.type()).isEqualTo(DocumentType.TEXT);
        assertThat(parsed.text()).contains("第一段").contains("第二段");
    }

    @Test
    void stripsByteOrderMark() throws IOException {
        Path file = tempDir.resolve("bom.md");
        Files.write(file, "\uFEFF# 标题".getBytes(StandardCharsets.UTF_8));

        ParsedDocument parsed = markdownParser.parse(file);

        assertThat(parsed.text()).isEqualTo("# 标题");
    }

    @Test
    void rejectsNonUtf8File() throws IOException {
        Path file = tempDir.resolve("gbk.txt");
        Files.write(file, new byte[]{(byte) 0xFF, (byte) 0xFE, 0x41});

        assertThatThrownBy(() -> txtParser.parse(file))
                .isInstanceOf(DocumentParseException.class)
                .hasMessageContaining("UTF-8");
    }
}
