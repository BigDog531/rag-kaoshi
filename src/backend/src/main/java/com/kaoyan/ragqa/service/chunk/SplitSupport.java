package com.kaoyan.ragqa.service.chunk;

import java.util.ArrayList;
import java.util.List;

/**
 * 分块共用逻辑：句子切分、重叠、贪心组块、小块合并。
 * 全部线性扫描，避免对大文本跑复杂正则或反复 split。
 */
final class SplitSupport {

    private static final String SENTENCE_ENDS = "。！？；!?;\n";

    private SplitSupport() {
    }

    static Iterable<String> lines(String text) {
        return () -> text.lines().iterator();
    }

    /** 按段落/句子片段的先后顺序贪心组块；只有真正切开时才加重叠，跨节不强行重叠。 */
    static List<String> assemble(List<String> pieces, int budget, int overlapChars, int minChars) {
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String raw : pieces) {
            String piece = raw.strip();
            if (piece.isEmpty()) {
                continue;
            }
            if (current.length() == 0) {
                current.append(piece);
            } else if (current.length() + 1 + piece.length() <= budget) {
                current.append('\n').append(piece);
            } else {
                String done = current.toString();
                chunks.add(done);
                current.setLength(0);
                // 表格/代码块自带表头或围栏，再加重叠反而把结构打乱，故跳过
                String overlap = isStructured(piece) ? "" : overlapTail(done, overlapChars);
                if (!overlap.isEmpty() && overlap.length() + 1 + piece.length() <= budget) {
                    current.append(overlap).append('\n');
                }
                current.append(piece);
            }
        }
        if (current.length() > 0) {
            chunks.add(current.toString());
        }
        return mergeTiny(chunks, budget, minChars);
    }

    /** 超长段落优先按句末标点切；单句仍超长再硬切到 maxChars。 */
    static List<String> splitBySentence(String text, int maxChars) {
        List<String> pieces = new ArrayList<>();
        StringBuilder sentence = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            sentence.append(c);
            if (SENTENCE_ENDS.indexOf(c) >= 0) {
                addPiece(pieces, sentence, maxChars);
            } else if (sentence.length() >= maxChars) {
                addPiece(pieces, sentence, maxChars);
            }
        }
        addPiece(pieces, sentence, maxChars);
        return pieces;
    }

    private static void addPiece(List<String> pieces, StringBuilder buffer, int maxChars) {
        String value = buffer.toString().strip();
        buffer.setLength(0);
        if (value.isEmpty()) {
            return;
        }
        int start = 0;
        while (value.length() - start > maxChars) {
            pieces.add(value.substring(start, start + maxChars));
            start += maxChars;
        }
        if (start < value.length()) {
            pieces.add(value.substring(start));
        }
    }

    /** 表格与围栏代码块是有结构的最小单元，分块时不应被重叠前缀污染。 */
    private static boolean isStructured(String piece) {
        String first = piece.lines().findFirst().orElse("").strip();
        return first.startsWith("|") || first.startsWith("```") || first.startsWith("~~~");
    }

    /** 取上一块末尾的重叠内容，尽量从完整句子开始，避免把句子切成两半。 */
    private static String overlapTail(String chunk, int overlapChars) {
        if (overlapChars <= 0 || chunk.length() <= overlapChars) {
            return chunk;
        }
        String tail = chunk.substring(chunk.length() - overlapChars);
        for (int i = 0; i < tail.length(); i++) {
            if (SENTENCE_ENDS.indexOf(tail.charAt(i)) >= 0) {
                String sentenceStart = tail.substring(i + 1).stripLeading();
                return sentenceStart.isEmpty() ? tail : sentenceStart;
            }
        }
        return tail;
    }

    /** 同一节内末尾出现过小的块，能并进上一块就并，减少碎片。 */
    private static List<String> mergeTiny(List<String> chunks, int budget, int minChars) {
        if (chunks.size() <= 1) {
            return chunks;
        }
        List<String> merged = new ArrayList<>(chunks);
        for (int i = merged.size() - 1; i > 0; i--) {
            String current = merged.get(i);
            String previous = merged.get(i - 1);
            if (current.length() < minChars && previous.length() + 1 + current.length() <= budget) {
                merged.set(i - 1, previous + "\n" + current);
                merged.remove(i);
            }
        }
        return merged;
    }
}
