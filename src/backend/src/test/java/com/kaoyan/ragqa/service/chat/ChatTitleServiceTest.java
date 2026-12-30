package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.repository.ChatMessageJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionRepository;
import com.kaoyan.ragqa.service.llm.ChatResult;
import com.kaoyan.ragqa.service.llm.LlmConfig;
import com.kaoyan.ragqa.service.llm.LlmGateway;
import com.kaoyan.ragqa.service.llm.ResolvedLlmConfig;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 自动标题是「锦上添花」：只在首轮覆盖占位标题，用户改过名不抢，模型乱输出不落库，
 * 任何失败都不能抛给问答主链路。
 */
class ChatTitleServiceTest {

    private static final ResolvedLlmConfig CONFIG = new ResolvedLlmConfig(
            1L, "默认",
            new LlmConfig("openai-compat", "https://api.example.com", "k", "deepseek-chat", 0.3, 1000),
            BigDecimal.ZERO, BigDecimal.ZERO);

    private final ChatSessionRepository sessions = mock(ChatSessionRepository.class);
    private final ChatMessageJdbcRepository messages = mock(ChatMessageJdbcRepository.class);
    private final LlmGateway gateway = mock(LlmGateway.class);
    private final ChatTitleService service = new ChatTitleService(sessions, messages, gateway);

    private static ChatSession session(String title) {
        return new ChatSession(1L, 2L, title);
    }

    @Test
    void normalizeStripsQuotesAndPunctuationAndCapsLength() {
        assertThat(ChatTitleService.normalize("「IPv4 地址结构」")).isEqualTo("IPv4 地址结构");
        assertThat(ChatTitleService.normalize("标题：TCP 三次握手。")).isEqualTo("TCP 三次握手");
        assertThat(ChatTitleService.normalize("**子网划分与 CIDR**")).isEqualTo("子网划分与 CIDR");
        assertThat(ChatTitleService.normalize("这是一句特别特别长的名称用来测试截断长度")).hasSize(12);
        assertThat(ChatTitleService.normalize("抱歉，我无法生成")).isNull();
        assertThat(ChatTitleService.normalize("   ")).isNull();
        assertThat(ChatTitleService.normalize(null)).isNull();
    }

    @Test
    void firstTurnReplacesPlaceholderTitle() {
        String question = "我想知道什么是ipv4？具体内容是啥样的";
        ChatSession session = session(ChatSessionService.autoTitle(question));
        when(messages.countBySessionId(7L)).thenReturn(2L);
        when(sessions.findByIdAndUserId(7L, 1L)).thenReturn(Optional.of(session));
        when(gateway.chat(any(), any(), eq(CONFIG)))
                .thenReturn(new ChatResult("IPv4 地址结构", "deepseek-chat", false));

        service.generateIfFirstTurn(7L, 1L, question, "IPv4 是网络层的地址……", CONFIG);

        assertThat(session.getTitle()).isEqualTo("IPv4 地址结构");
        verify(sessions).save(session);
    }

    @Test
    void laterTurnsDoNotCallModel() {
        when(messages.countBySessionId(7L)).thenReturn(4L);

        service.generateIfFirstTurn(7L, 1L, "什么是 ipv4", "答案", CONFIG);

        verify(gateway, never()).chat(any(), any(), any());
        verify(sessions, never()).save(any());
    }

    @Test
    void userRenamedTitleIsNotOverwritten() {
        ChatSession session = session("我自己起的名字");
        when(messages.countBySessionId(7L)).thenReturn(2L);
        when(sessions.findByIdAndUserId(7L, 1L)).thenReturn(Optional.of(session));

        service.generateIfFirstTurn(7L, 1L, "什么是 ipv4", "答案", CONFIG);

        verify(gateway, never()).chat(any(), any(), any());
        assertThat(session.getTitle()).isEqualTo("我自己起的名字");
    }

    @Test
    void modelFailureIsSwallowedAndTitleKept() {
        String question = "什么是 ipv4";
        ChatSession session = session(ChatSessionService.autoTitle(question));
        when(messages.countBySessionId(7L)).thenReturn(2L);
        when(sessions.findByIdAndUserId(7L, 1L)).thenReturn(Optional.of(session));
        when(gateway.chat(any(), any(), any())).thenThrow(new IllegalStateException("上游超时"));

        service.generateIfFirstTurn(7L, 1L, question, "答案", CONFIG);

        assertThat(session.getTitle()).isEqualTo("什么是 ipv4");
        verify(sessions, never()).save(any());
    }
}
