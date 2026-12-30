package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.MessageRole;
import com.kaoyan.ragqa.repository.ChatMessageJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 会话历史接口集成测试：会话列表（含消息数）+ 消息按时间升序回放 + 引用 JSONB 解析。
 * 全部走真实 PostgreSQL，不做 mock，避免“接口形状对、数据其实是假的”。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ChatHistoryControllerTest {

    private static final String CITED = """
            [{"index":1,"chunkId":1001,"documentId":247,"fileName":"408-计算机网络.md",
              "text":"CSMA/CD 片段","score":0.75}]""";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private ChatSessionRepository chatSessionRepository;

    @Autowired
    private ChatMessageJdbcRepository chatMessageJdbcRepository;

    private long knowledgeBaseId;

    @BeforeEach
    void setUp() {
        knowledgeBaseId = knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, "F8-history-" + UUID.randomUUID(), "会话历史测试库")).getId();
    }

    @Test
    void listsSessionsNewestFirstWithMessageCount() throws Exception {
        long empty = createSession("空会话");
        long withMessages = createSession("有消息的会话");
        chatMessageJdbcRepository.insert(withMessages, MessageRole.USER, "问题", "[]");
        chatMessageJdbcRepository.insert(withMessages, MessageRole.ASSISTANT, "回答", CITED);

        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                // 同秒创建时用 id 倒序兜底，最后创建的排第一
                .andExpect(jsonPath("$[0].sessionId").value(withMessages))
                .andExpect(jsonPath("$[0].title").value("有消息的会话"))
                .andExpect(jsonPath("$[0].messageCount").value(2))
                .andExpect(jsonPath("$[1].sessionId").value(empty))
                .andExpect(jsonPath("$[1].messageCount").value(0))
                .andExpect(jsonPath("$[0].createdAt").isString());
    }

    @Test
    void sessionListIsScopedToKnowledgeBase() throws Exception {
        long otherKb = knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, "F8-other-" + UUID.randomUUID(), null)).getId();
        createSession("本库会话");
        long otherSession = chatSessionRepository.saveAndFlush(
                new ChatSession(1L, otherKb, "别的库会话")).getId();

        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));

        assertThatIdNotReturned(otherSession);
    }

    @Test
    void rejectsUnknownKnowledgeBase() throws Exception {
        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("资源不存在"));
    }

    @Test
    void rejectsLimitOutOfRange() throws Exception {
        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId)
                        .param("limit", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("limit 必须在 1..50 之间"));

        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId)
                        .param("limit", "51"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void messagesAreReturnedInAscendingOrderWithParsedCitations() throws Exception {
        long sessionId = createSession("回放会话");
        chatMessageJdbcRepository.insert(sessionId, MessageRole.USER, "CSMA/CD 怎么冲突检测", "[]");
        chatMessageJdbcRepository.insert(sessionId, MessageRole.ASSISTANT, "先听后发[1]", CITED);

        mockMvc.perform(get("/api/sessions/{sessionId}/messages", sessionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].role").value("USER"))
                .andExpect(jsonPath("$[0].content").value("CSMA/CD 怎么冲突检测"))
                .andExpect(jsonPath("$[0].citations", hasSize(0)))
                .andExpect(jsonPath("$[1].role").value("ASSISTANT"))
                .andExpect(jsonPath("$[1].citations", hasSize(1)))
                .andExpect(jsonPath("$[1].citations[0].index").value(1))
                .andExpect(jsonPath("$[1].citations[0].chunkId").value(1001))
                .andExpect(jsonPath("$[1].citations[0].fileName").value("408-计算机网络.md"))
                .andExpect(jsonPath("$[1].messageId").isNumber())
                .andExpect(jsonPath("$[1].createdAt").isString());
    }

    @Test
    void dirtyCitationsDegradeToEmptyInsteadOfFailing() throws Exception {
        long sessionId = createSession("脏引用会话");
        // 结构不对（对象而非数组）：整页历史不能因为一条旧数据 500
        chatMessageJdbcRepository.insert(sessionId, MessageRole.ASSISTANT, "旧回答", "{\"bad\":1}");

        mockMvc.perform(get("/api/sessions/{sessionId}/messages", sessionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].citations", hasSize(0)));
    }

    /** D101：旧库里「自述未覆盖却挂着引用」的回答，刷新回读时引用必须清空。 */
    @Test
    void storedUncoveredAnswerDropsLegacyCitationsOnRead() throws Exception {
        long sessionId = createSession("旧未覆盖会话");
        chatMessageJdbcRepository.insert(sessionId, MessageRole.USER, "量子计算 Shor 算法复杂度", "[]");
        chatMessageJdbcRepository.insert(sessionId, MessageRole.ASSISTANT,
                "【结论】知识库未覆盖本题的直接答案（模型知识，资料未覆盖）。\n【资料】[1] CSMA/CD 片段", CITED);

        mockMvc.perform(get("/api/sessions/{sessionId}/messages", sessionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[1].role").value("ASSISTANT"))
                .andExpect(jsonPath("$[1].citations", hasSize(0)))
                .andExpect(jsonPath("$[1].content").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("[1]"))));
    }

    /** 正常带引用的历史回答不受影响，避免一刀切把引用全清掉。 */
    @Test
    void storedGroundedAnswerKeepsCitationsOnRead() throws Exception {
        long sessionId = createSession("正常引用会话");
        chatMessageJdbcRepository.insert(sessionId, MessageRole.ASSISTANT, "先听后发[1]", CITED);

        mockMvc.perform(get("/api/sessions/{sessionId}/messages", sessionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].citations", hasSize(1)));
    }

    @Test
    void rejectsUnknownSession() throws Exception {
        mockMvc.perform(get("/api/sessions/{sessionId}/messages", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("资源不存在"));
    }

    @Test
    void errorMessagesAreExposedWithErrorFlag() throws Exception {
        long sessionId = createSession("失败留痕会话");
        chatMessageJdbcRepository.insert(sessionId, MessageRole.USER, "问题", "[]");
        chatMessageJdbcRepository.insert(sessionId, MessageRole.ASSISTANT,
                "生成失败：启用大模型必须配置 LLM_API_KEY", "[]", true);

        mockMvc.perform(get("/api/sessions/{sessionId}/messages", sessionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].error").value(false))
                .andExpect(jsonPath("$[1].error").value(true))
                .andExpect(jsonPath("$[1].content")
                        .value("生成失败：启用大模型必须配置 LLM_API_KEY"))
                .andExpect(jsonPath("$[1].citations", hasSize(0)));
    }

    @Test
    void deleteRemovesSessionAndItsMessages() throws Exception {
        long sessionId = createSession("待删除会话");
        chatMessageJdbcRepository.insert(sessionId, MessageRole.USER, "问题", "[]");
        chatMessageJdbcRepository.insert(sessionId, MessageRole.ASSISTANT, "回答", "[]");

        mockMvc.perform(delete("/api/sessions/{sessionId}", sessionId))
                .andExpect(status().isNoContent());

        // 删完再走读接口：会话和消息都必须查不到了
        mockMvc.perform(get("/api/sessions/{sessionId}/messages", sessionId))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        assertThat(chatMessageJdbcRepository.findBySessionId(sessionId)).isEmpty();
    }

    @Test
    void deleteRejectsUnknownSession() throws Exception {
        mockMvc.perform(delete("/api/sessions/{sessionId}", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("资源不存在"));
    }

    @Test
    void listIncludesUpdatedAtAndSupportsOffsetPaging() throws Exception {
        long first = createSession("第一页会话");
        long second = createSession("第二页会话");
        long third = createSession("第三页会话");

        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId)
                        .param("limit", "2")
                        .param("offset", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].sessionId").value(third))
                .andExpect(jsonPath("$[0].updatedAt").isString())
                .andExpect(jsonPath("$[1].sessionId").value(second));

        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId)
                        .param("limit", "2")
                        .param("offset", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].sessionId").value(first));
    }

    @Test
    void searchMatchesTitleAndMessageContent() throws Exception {
        long byTitle = createSession("网络层路由协议笔记");
        long byMessage = createSession("随便聊聊");
        chatMessageJdbcRepository.insert(byMessage, MessageRole.USER, "CSMA/CD 怎么冲突检测", "[]");
        createSession("无关会话");

        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId)
                        .param("q", "路由"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].sessionId").value(byTitle));

        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId)
                        .param("q", "csma"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].sessionId").value(byMessage));
    }

    @Test
    void searchEscapesLikeWildcards() throws Exception {
        long percent = createSession("100%通过率");
        createSession("100分通过率");

        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId)
                        .param("q", "100%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].sessionId").value(percent));
    }

    @Test
    void rejectsBadOffsetOrSearchLength() throws Exception {
        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId)
                        .param("offset", "-1"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId)
                        .param("q", "字".repeat(101)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void renameUpdatesTitleAndKeepsMessages() throws Exception {
        long sessionId = createSession("旧标题");
        chatMessageJdbcRepository.insert(sessionId, MessageRole.USER, "问题", "[]");

        mockMvc.perform(put("/api/sessions/{sessionId}", sessionId)
                        .contentType("application/json")
                        .content("{\"title\":\"  新标题  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value(sessionId))
                .andExpect(jsonPath("$.title").value("新标题"))
                .andExpect(jsonPath("$.messageCount").value(1))
                .andExpect(jsonPath("$.updatedAt").isString());

        mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId)
                        .param("q", "新标题"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].title").value("新标题"));
    }

    @Test
    void renameRejectsBlankTooLongAndUnknownSession() throws Exception {
        long sessionId = createSession("旧标题");
        mockMvc.perform(put("/api/sessions/{sessionId}", sessionId)
                        .contentType("application/json")
                        .content("{\"title\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("会话标题不能为空"));
        mockMvc.perform(put("/api/sessions/{sessionId}", sessionId)
                        .contentType("application/json")
                        .content("{\"title\":\"" + "字".repeat(101) + "\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/api/sessions/{sessionId}", 999_999L)
                        .contentType("application/json")
                        .content("{\"title\":\"新标题\"}"))
                .andExpect(status().isNotFound());
    }

    private long createSession(String title) {
        return chatSessionRepository.saveAndFlush(
                new ChatSession(1L, knowledgeBaseId, title)).getId();
    }

    private void assertThatIdNotReturned(long sessionId) throws Exception {
        String body = mockMvc.perform(get("/api/knowledge-bases/{kbId}/sessions", knowledgeBaseId))
                .andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(body)
                .doesNotContain("\"sessionId\":" + sessionId);
    }
}
