package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.service.llm.ChatTurn;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 多轮追问的检索改写（纯函数，无状态）。
 *
 * <p>why：向量检索原来只用当前这句话做 query。用户问完「进程」接着说
 * 「请出一个简单的选择题，内容围绕刚刚说的事情」，当前句里没有「进程」二字，
 * 检索会随机命中别的章节（例如 IPv4），模型又被要求只依据 &lt;资料&gt;，于是出的题跑题。
 * 这里在检索前识别追问，把最近一次非追问的用户问题作为主题锚点拼回检索 query，
 * 并把主题提示一并交给 Prompt。</p>
 *
 * <p>保守原则：只有出现明确指代/承接词，或「出题/选择题」这类不含具体主题的请求时，
 * 才拼接上文；用户开了新话题（如「IPv4 首部多长」）时保持原问题不变。</p>
 */
public final class ConversationQueryResolver {

    private static final int MAX_TOPIC_CHARS = 300;

    /** 明确指向对话上文的词；排除「其它」里的「它」。 */
    private static final Pattern REFERENCE_CUE = Pattern.compile(
            "刚刚|刚才|刚说|上面|上述|前面|之前说|之前提|上一条|上一轮|上轮|上一个|此前"
                    + "|这个|那个|这些|那些|这道|这题|那题|该题|该考点|该知识点"
                    + "|(?<!其)它|它们|继续|接着|再说|再讲|再详细|详细说说|展开说说"
                    + "|具体说说|举个例子|举例说明|换一种说法|还有呢|还有吗|然后呢|什么意思|怎么理解"
                    + "|再来一道|再出一道|再来一题");

    /** 省略式追问的长度上限：超过这个长度更像一个完整的独立问题。 */
    private static final int MAX_ELLIPTICAL_LENGTH = 20;

    /** 以「呢/吗」收尾的省略问句，例如「空间复杂度呢？」；完整问句「IPv4 首部长度是多少？」不会命中。 */
    private static final Pattern ELLIPTICAL_ENDING = Pattern.compile("(呢|吗)[？?\\s]*$");

    /** 不点主题的简短疑问句，例如「怎么算的」「如何推导」；带逗号/句号的完整问句不在此列。 */
    private static final Pattern SHORT_WH_QUESTION = Pattern.compile(
            "^(怎么|如何|为什么|为啥|咋)[^，。,.；;！!？?]{0,10}[？?]?$");

    /** 英文/数字实体词（IPv4、TCP、408 等）：出现锚点里没有的实体时按新话题处理，不拼接上文。 */
    private static final Pattern ASCII_TERM = Pattern.compile("[A-Za-z0-9]+(?:[./+-][A-Za-z0-9]+)*");

    /** 多于一个分句的句子不算省略式追问。 */
    private static final Pattern CLAUSE_BREAK = Pattern.compile("[，,。；;！!]");

    /** 只有疑问词、没有主语的极短追问，例如「为什么？」。 */
    private static final Pattern BARE_FOLLOW_UP = Pattern.compile(
            "^(为什么|为啥|怎么|如何|真的吗)[？?吗呢\\s]*$");

    /** 请求模型出题的句式，例如「出一道选择题」「给我出几道单选题」「考考我」。 */
    private static final Pattern QUIZ_REQUEST = Pattern.compile(
            "(出|来|给).{0,8}(选择题|单选题|题目|题)|考考我|出题");

    /** 去掉出题指令里的客套词和指代词，剩下的才是用户额外点名的主题。 */
    private static final Pattern FILLER = Pattern.compile(
            "请问|请|帮我|给我|麻烦|考考我|再|来|出|一道|一个|几道|几个|两道|三道|四道|五道"
                    + "|简单的|简单|基础的|基础|选择题|单选题|题目|题|内容|围绕|关于|有关"
                    + "|一下|刚刚|刚才|刚说|上面|上述|前面|之前|说的|讲到|提到|事情|知识点|考点"
                    + "|这个概念|这个|那个|这些|那些|那|它|它们|继续|接着|说说|讲讲|解释|为什么|为啥|怎么|如何|真的吗"
                    + "|呗|吧|吗|呢|的|了|和|与|并"
                    + "|[\\s？?，。,.、：:；;！!“”\"'（）()]");

    private ConversationQueryResolver() {
    }

    public record ContextualQuery(String retrievalQuery, String topicHint, boolean followUp) {
    }

    public static ContextualQuery resolve(String question, List<ChatTurn> history) {
        String current = question == null ? "" : question.strip();
        List<String> previousUserMessages = extractUserMessages(history);
        if (current.isEmpty() || previousUserMessages.isEmpty()) {
            return new ContextualQuery(current, null, false);
        }
        boolean cued = looksLikeFollowUp(current);
        String anchor = findTopicAnchor(previousUserMessages);
        if (anchor == null) {
            return new ContextualQuery(current, null, false);
        }
        // 没有指代词的省略式短追问（「空间复杂度呢？」「怎么算的」）：短、单句、不带新实体才拼接上文
        if (!cued && !isEllipticalFollowUp(current, anchor)) {
            return new ContextualQuery(current, null, false);
        }
        String residual = stripFillers(current);
        String retrievalQuery = residual.isEmpty() || residual.equals(anchor)
                ? anchor
                : anchor + " " + residual;
        return new ContextualQuery(retrievalQuery, truncate(anchor), true);
    }

    /**
     * 省略主语的短追问判定：问句足够短、只有一个分句、以「呢/吗」收尾或是不点主题的简短疑问句，
     * 且没有出现锚点以外的英文/数字实体（「TCP 三次握手呢？」这种新实体不进追问）。
     */
    private static boolean isEllipticalFollowUp(String question, String anchor) {
        if (question.length() > MAX_ELLIPTICAL_LENGTH || CLAUSE_BREAK.matcher(question).find()) {
            return false;
        }
        boolean elliptical = ELLIPTICAL_ENDING.matcher(question).find()
                || SHORT_WH_QUESTION.matcher(question).find();
        if (!elliptical) {
            return false;
        }
        String anchorLower = anchor.toLowerCase(Locale.ROOT);
        Matcher terms = ASCII_TERM.matcher(question);
        while (terms.find()) {
            if (!anchorLower.contains(terms.group().toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        return true;
    }

    private static boolean looksLikeFollowUp(String question) {
        if (REFERENCE_CUE.matcher(question).find() || BARE_FOLLOW_UP.matcher(question).find()) {
            return true;
        }
        // 「请出一个简单的选择题」没说主题，算追问；「出一道关于 IPv4 的选择题」有主题，不算
        return QUIZ_REQUEST.matcher(question).find() && stripFillers(question).isEmpty();
    }

    private static List<String> extractUserMessages(List<ChatTurn> history) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        List<String> users = new ArrayList<>();
        for (ChatTurn turn : history) {
            if (turn == null || turn.content() == null) {
                continue;
            }
            String role = turn.role();
            if (role != null && "user".equalsIgnoreCase(role)) {
                String content = turn.content().strip();
                if (!content.isEmpty()) {
                    users.add(content);
                }
            }
        }
        return users;
    }

    /**
     * 从最近一条用户消息往前找主题锚点；如果上一轮本身也是「围绕刚刚说的出题」这类追问，
     * 继续往前找，直到找到真正带主题的那条用户问题。
     */
    private static String findTopicAnchor(List<String> previousUserMessages) {
        for (int i = previousUserMessages.size() - 1; i >= 0; i--) {
            String message = previousUserMessages.get(i);
            if (!looksLikeFollowUp(message)) {
                return truncate(message);
            }
        }
        return truncate(previousUserMessages.get(previousUserMessages.size() - 1));
    }

    private static String stripFillers(String text) {
        return FILLER.matcher(text).replaceAll("")
                .replaceAll("\\s+", " ")
                .strip();
    }

    private static String truncate(String text) {
        String stripped = text == null ? "" : text.strip();
        return stripped.length() <= MAX_TOPIC_CHARS
                ? stripped
                : stripped.substring(0, MAX_TOPIC_CHARS);
    }
}