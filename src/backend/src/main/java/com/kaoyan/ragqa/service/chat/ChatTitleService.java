package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.config.AsyncConfig;
import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.repository.ChatMessageJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionRepository;
import com.kaoyan.ragqa.service.llm.ChatRequest;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.LlmCallContext;
import com.kaoyan.ragqa.service.llm.LlmCallType;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 会话标题自动概括（D112）。
 *
 * <p>为什么不在建会话时生成：建会话发生在检索之前，此时还没有答案，只能拿问题猜；
 * 而「问题 + 答案摘要」才是最像这个会话主题的东西。所以改成首轮回答落库之后再异步补一次，
 * 用户在列表里看到的是「IPv4 地址结构」而不是「我想知道什么是 ipv4？具体内容是啥样…」。</p>
 *
 * <p>三条克制：① 只跑首轮（消息数恰好为 2），不每轮都调模型；
 * ② 只在标题仍是「首问截断」占位时覆盖，用户改过的名字不抢；
 * ③ 任何异常都吞掉只记日志——标题是锦上添花，不能反噬问答。</p>
 */
@Service
public class ChatTitleService {

    /** 生成的标题上限：够概括一个知识点，又不至于把列表撑成一句话。 */
    static final int MAX_TITLE_CHARS = 12;

    /** 给模型的答案摘要长度：只要主题，不要整段推导。 */
    static final int ANSWER_EXCERPT_CHARS = 200;

    /** 首轮会话的消息数（1 问 + 1 答）；不相等说明不是首轮，直接跳过。 */
    private static final long FIRST_TURN_MESSAGES = 2;

    private static final String SYSTEM_PROMPT = """
            你是会话标题生成器，只输出标题本身。
            规则：
            1. 用中文写一个 6–12 字的标题，概括用户这次问了哪个知识点。
            2. 只输出标题，不要引号、不要括号、不要句末标点、不要解释、不要出现“标题”二字。
            3. 不要添加问题里没有的新名词；拿不准就沿用问题里的原词。
            """;

    private static final Logger log = LoggerFactory.getLogger(ChatTitleService.class);

    private final ChatSessionRepository chatSessionRepository;
    private final ChatMessageJdbcRepository chatMessageRepository;
    private final LlmGateway llmGateway;

    /** 默认开启；单测里直接 new 出来也能正常工作（Spring 环境下由配置覆盖）。 */
    @Value("${app.chat.title-auto-enabled:true}")
    private boolean enabled = true;

    public ChatTitleService(ChatSessionRepository chatSessionRepository,
                            ChatMessageJdbcRepository chatMessageRepository,
                            LlmGateway llmGateway) {
        this.chatSessionRepository = chatSessionRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.llmGateway = llmGateway;
    }

    /**
     * 首轮问答结束后调用：立刻返回，真正生成在 titleExecutor 里做。
     * 调用方（RagChatService）在落库之后调用，因此此处能读到刚写入的两条消息。
     */
    @Async(AsyncConfig.TITLE_EXECUTOR)
    public void generateIfFirstTurn(Long sessionId, Long userId, String question,
                                    String answer, ResolvedLlmConfig config) {
        if (!enabled || sessionId == null || question == null || question.isBlank()
                || answer == null || answer.isBlank() || config == null) {
            return;
        }
        try {
            if (chatMessageRepository.countBySessionId(sessionId) != FIRST_TURN_MESSAGES) {
                return;
            }
            ChatSession session = chatSessionRepository.findByIdAndUserId(sessionId, userId)
                    .orElse(null);
            if (session == null || !ChatSessionService.autoTitle(question).equals(session.getTitle())) {
                // 用户已经手动改过标题，尊重用户
                return;
            }
            ChatResult result = llmGateway.chat(
                    new LlmCallContext(userId, session.getKnowledgeBaseId(), sessionId,
                            LlmCallType.SESSION_TITLE),
                    new ChatRequest(SYSTEM_PROMPT, userPrompt(question, answer), 0.3, List.of(), 64),
                    config);
            String title = normalize(result == null ? null : result.content());
            if (title == null || title.equals(session.getTitle())) {
                return;
            }
            session.setTitle(title);
            chatSessionRepository.save(session);
            log.info("会话标题已自动生成: sessionId={}, title={}", sessionId, title);
        }
        catch (RuntimeException e) {
            // 标题失败不能影响问答：只留一条 debug 级日志
            log.debug("会话标题自动生成失败（忽略）: sessionId={}, 原因={}", sessionId, e.getMessage());
        }
    }

    static String userPrompt(String question, String answer) {
        String excerpt = answer.strip();
        if (excerpt.length() > ANSWER_EXCERPT_CHARS) {
            excerpt = excerpt.substring(0, ANSWER_EXCERPT_CHARS);
        }
        return "问题：" + question.strip() + "\n\n回答摘要：" + excerpt;
    }

    /**
     * 模型输出的收敛：去包裹符号、取首行、去句末标点、截到 12 字。
     * 返回 null 表示这个输出不能用（空、含拒绝话术、含网址等），保持原占位标题即可。
     */
    static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.strip();
        if (value.isEmpty()) {
            return null;
        }
        int lineBreak = value.indexOf('\n');
        if (lineBreak > 0) {
            value = value.substring(0, lineBreak).strip();
        }
        value = value.replaceFirst("^(标题[:：]?|题目[:：]?)", "").strip();
        value = trimWrapping(value);
        value = value.replaceAll("[。！？；，、,.;:!?\\s]+$", "").strip();
        value = value.replaceAll("\\s+", " ");
        if (value.isEmpty() || value.length() < 2) {
            return null;
        }
        if (value.contains("抱歉") || value.contains("无法") || value.contains("标题")
                || value.contains("http") || value.contains("作为一个")) {
            return null;
        }
        if (value.length() > MAX_TITLE_CHARS) {
            value = value.substring(0, MAX_TITLE_CHARS);
        }
        return value;
    }

    /** 去掉成对的引号/书名号/星号/井号包裹（模型特别爱加）。 */
    private static String trimWrapping(String value) {
        String result = value;
        boolean changed = true;
        while (changed && result.length() >= 2) {
            changed = false;
            char first = result.charAt(0);
            char last = result.charAt(result.length() - 1);
            if ((first == '“' && last == '”') || (first == '"' && last == '"')
                    || (first == '\'' && last == '\'') || (first == '「' && last == '」')
                    || (first == '《' && last == '》') || (first == '【' && last == '】')) {
                result = result.substring(1, result.length() - 1).strip();
                changed = true;
            }
            else if (first == '#' || first == '*' || first == '-') {
                result = result.substring(1).strip();
                changed = true;
            }
        }
        // 单边残留的 ** / ## （模型常把整句加粗）
        return result.replaceAll("[*#]+$", "").strip();
    }
}
