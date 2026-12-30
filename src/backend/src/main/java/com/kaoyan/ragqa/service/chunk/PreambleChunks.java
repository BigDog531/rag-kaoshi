package com.kaoyan.ragqa.service.chunk;

import java.util.List;

/**
 * 识别 Markdown 资料开头的「说明块」（D115）。
 *
 * 说明块 = 文档 H1 标题下、第一个正文章节之前的那段 `>` 引用说明：
 * 适用 / 标注规则 / 内容来源 / 本资料已覆盖 / 待补充 / 用途……
 * 切块时它被切成文档开头的独立块（通常是 chunk 0，长一点会续到 chunk 1、2）。
 * 它不是知识点，但块短、语义纯、满是「用途 / 覆盖 / 回答 / 提问」这类通用词，
 * 检索「是什么 / 作用」类问题时分数很高，会挤掉真正讲知识点的块，所以检索时整块剔除。
 *
 * 判定只看 raw_text（不改库、不用重新入库）：
 * 1) 首行是标题路径，且只有一级（不含 " > "）——正文块至少带一级小节路径；
 * 2) 正文里有 `>` 开头的引用行，且出现说明块的固定标记词（适用：/ 用途：/ 已覆盖：/ 待补充：/ 来源：…）。
 * 纯文本块（没有标题路径前缀）和带引用块的正常正文都不会被误杀。
 */
public final class PreambleChunks {

    private static final List<String> META_MARKERS = List.of(
            "适用：", "用途：", "标注规则：", "标注：", "内容来源：", "来源：",
            "已覆盖：", "覆盖：", "待补充：");

    private PreambleChunks() {
    }

    public static boolean isPreamble(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return false;
        }
        int newline = rawText.indexOf('\n');
        if (newline <= 0) {
            return false;
        }
        String path = rawText.substring(0, newline).strip();
        if (path.isEmpty() || path.contains(" > ")) {
            return false;
        }
        String body = rawText.substring(newline + 1);
        boolean hasQuoteLine = false;
        for (String line : body.split("\n")) {
            if (line.stripLeading().startsWith(">")) {
                hasQuoteLine = true;
                break;
            }
        }
        if (!hasQuoteLine) {
            return false;
        }
        for (String marker : META_MARKERS) {
            if (body.contains(marker)) {
                return true;
            }
        }
        return false;
    }
}