package com.kaoyan.ragqa.service.parse;

/**
 * 文本归一化工具（包内共享）：
 * 去 BOM、统一换行；PDF 额外去分页符、压缩空行、合并单换行、删除汉字之间被插入的空格。
 * 全部用线性扫描，避免对大文本跑复杂正则。
 */
final class TextNormalizer {

    private static final char BOM = '\uFEFF';

    private TextNormalizer() {
    }

    static String normalizeLineEndings(String text) {
        String value = text.startsWith(String.valueOf(BOM)) ? text.substring(1) : text;
        if (value.indexOf('\r') < 0) {
            return value;
        }
        return value.replace("\r\n", "\n").replace('\r', '\n');
    }

    static String normalizePdfText(String text) {
        String value = normalizeLineEndings(text).replace("\f", "\n");
        value = collapseBlankLines(value);
        value = joinSingleLineBreaks(value);
        value = removeSpacesBetweenHan(value);
        return value.strip();
    }

    /** 连续 3 个以上换行压成 2 个，保留“空行 = 段落边界”。 */
    private static String collapseBlankLines(String value) {
        StringBuilder result = new StringBuilder(value.length());
        int newlineRun = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\n') {
                newlineRun++;
                if (newlineRun <= 2) {
                    result.append(c);
                }
            } else {
                newlineRun = 0;
                result.append(c);
            }
        }
        return result.toString();
    }

    /** PDF 每行都换行；单换行转空格，双换行（段落边界）保留。 */
    private static String joinSingleLineBreaks(String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean singleBreak = c == '\n'
                    && (i == 0 || value.charAt(i - 1) != '\n')
                    && (i + 1 >= value.length() || value.charAt(i + 1) != '\n');
            result.append(singleBreak ? ' ' : c);
        }
        return result.toString();
    }

    /**
     * PDF 抽出的中文常在汉字之间插空格（如“网 卡”），只删除两侧都是汉字的空格，
     * 不动英文单词内部空格。全角空格同样处理。
     */
    private static String removeSpacesBetweenHan(String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean blank = c == ' ' || c == '\u3000';
            if (blank && i > 0 && i + 1 < value.length()
                    && isHan(value.charAt(i - 1)) && isHan(value.charAt(i + 1))) {
                continue;
            }
            result.append(c);
        }
        return result.toString();
    }

    private static boolean isHan(char c) {
        return (c >= '\u3400' && c <= '\u4DBF')
                || (c >= '\u4E00' && c <= '\u9FFF')
                || (c >= '\uF900' && c <= '\uFAFF');
    }
}
