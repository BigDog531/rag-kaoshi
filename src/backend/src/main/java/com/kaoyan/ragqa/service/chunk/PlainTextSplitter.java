package com.kaoyan.ragqa.service.chunk;

import com.kaoyan.ragqa.config.ParseProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * TXT / PDF 分块：按空行分段，段落累积到上限；超长段落先按句子切，仍超长再硬切。
 * PDF 没有标题结构，headingPath 为空。
 */
@Component
public class PlainTextSplitter implements TextSplitter {

    private final ParseProperties.Chunking config;

    public PlainTextSplitter(ParseProperties properties) {
        this.config = properties.chunk();
    }

    @Override
    public List<TextChunk> split(String text) {
        int budget = config.maxChars();
        List<String> pieces = new ArrayList<>();
        for (String paragraph : paragraphs(text)) {
            if (paragraph.length() <= budget) {
                pieces.add(paragraph);
            } else {
                pieces.addAll(SplitSupport.splitBySentence(paragraph, budget));
            }
        }
        List<TextChunk> chunks = new ArrayList<>();
        for (String chunk : SplitSupport.assemble(
                pieces, budget, config.overlapChars(), config.minChars())) {
            chunks.add(new TextChunk("", chunk));
        }
        return chunks;
    }

    private static List<String> paragraphs(String text) {
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : SplitSupport.lines(text)) {
            if (line.isBlank()) {
                flush(current, result);
            } else {
                if (current.length() > 0) {
                    current.append('\n');
                }
                current.append(line);
            }
        }
        flush(current, result);
        return result;
    }

    private static void flush(StringBuilder current, List<String> paragraphs) {
        if (current.length() == 0) {
            return;
        }
        String value = current.toString().strip();
        current.setLength(0);
        if (!value.isEmpty()) {
            paragraphs.add(value);
        }
    }
}
