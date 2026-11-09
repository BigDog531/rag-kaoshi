package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.entity.Chunk;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.entity.enums.MessageRole;
import com.kaoyan.ragqa.repository.ChatMessageJdbcRepository;
import com.kaoyan.ragqa.repository.ChatSessionRepository;
import com.kaoyan.ragqa.repository.ChunkRepository;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 知识库接口集成测试：列表（F1 种子数据）+ 新建 + 改名改描述 + 删除级联（F8 多库管理）。
 * 新建用例在 @Transactional 内执行，结束后自动回滚，不污染真实库存。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class KnowledgeBaseControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private ChunkRepository chunkRepository;

    @Autowired
    private ChatSessionRepository chatSessionRepository;

    @Autowired
    private ChatMessageJdbcRepository chatMessageJdbcRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void listReturnsSeededKnowledgeBases() throws Exception {
        // 只断言种子库必须在列表里：开发库可能已有 F8 新建的库，不能断言"恰好两个"
        mockMvc.perform(get("/api/knowledge-bases"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", hasItems("四大件", "数学", "英语", "政治")))
                .andExpect(jsonPath("$[0].id").isNumber());
    }

    @Test
    void createPersistsNewKnowledgeBase() throws Exception {
        String name = "F8-" + UUID.randomUUID();

        mockMvc.perform(post("/api/knowledge-bases")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"description\":\"F8 新建库测试\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.description").value("F8 新建库测试"));

        // 写后回读，确认真的落库（而不是只返回了 DTO）
        KnowledgeBase saved = knowledgeBaseRepository.findByNameAndUserId(name, 1L).orElseThrow();
        assertThat(saved.getDescription()).isEqualTo("F8 新建库测试");
    }

    @Test
    void createRejectsBlankName() throws Exception {
        mockMvc.perform(post("/api/knowledge-bases")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("知识库名称不能为空"));
    }

    @Test
    void createRejectsDuplicateName() throws Exception {
        long before = knowledgeBaseRepository.count();

        mockMvc.perform(post("/api/knowledge-bases")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"四大件\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("知识库名称已存在"));

        assertThat(knowledgeBaseRepository.count()).isEqualTo(before);
    }

    @Test
    void updateRenamesKnowledgeBaseAndPersistsDescription() throws Exception {
        long kbId = createKnowledgeBase("F8-rename-");
        String newName = "F8-改名后-" + UUID.randomUUID();

        mockMvc.perform(put("/api/knowledge-bases/{kbId}", kbId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + newName + "\",\"description\":\"新的描述\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(kbId))
                .andExpect(jsonPath("$.name").value(newName))
                .andExpect(jsonPath("$.description").value("新的描述"));

        // 走 JDBC 回读数据库，绕开 JPA 一级缓存，证明确实写进了表
        String storedName = jdbcTemplate.queryForObject(
                "SELECT name FROM knowledge_base WHERE id = ?", String.class, kbId);
        String storedDescription = jdbcTemplate.queryForObject(
                "SELECT description FROM knowledge_base WHERE id = ?", String.class, kbId);
        assertThat(storedName).isEqualTo(newName);
        assertThat(storedDescription).isEqualTo("新的描述");
    }

    @Test
    void updateRejectsDuplicateBlankNameAndUnknownId() throws Exception {
        long kbId = createKnowledgeBase("F8-keep-");

        mockMvc.perform(put("/api/knowledge-bases/{kbId}", kbId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"四大件\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("知识库名称已存在"));

        mockMvc.perform(put("/api/knowledge-bases/{kbId}", kbId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("知识库名称不能为空"));

        mockMvc.perform(put("/api/knowledge-bases/{kbId}", 999_999L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"随便改\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("资源不存在"));
    }

    @Test
    void deleteRemovesDocumentsChunksAndChatSessions() throws Exception {
        long kbId = createKnowledgeBase("F8-delete-");
        long documentId = documentRepository.saveAndFlush(new Document(
                kbId, "删除测试.txt", kbId + "/删除测试.txt", null, DocumentStatus.INDEXED)).getId();
        chunkRepository.saveAndFlush(new Chunk(documentId, kbId, 0, "片段内容"));
        long sessionId = chatSessionRepository.saveAndFlush(
                new ChatSession(1L, kbId, "待删会话")).getId();
        chatMessageJdbcRepository.insert(sessionId, MessageRole.USER, "问题", "[]");

        mockMvc.perform(delete("/api/knowledge-bases/{kbId}", kbId))
                .andExpect(status().isNoContent());

        assertThat(knowledgeBaseRepository.findById(kbId)).isEmpty();
        assertThat(countByKb("document", kbId)).isZero();
        assertThat(countByKb("chunk", kbId)).isZero();
        // 会话是 JdbcTemplate 删的，Hibernate 一级缓存里还留着实体，必须查库确认
        assertThat(countByKb("chat_session", kbId)).isZero();
        assertThat(countById("chat_session", sessionId)).isZero();
        assertThat(countMessages(sessionId)).isZero();
    }

    @Test
    void deleteIsRejectedWhileDocumentsAreParsing() throws Exception {
        long kbId = createKnowledgeBase("F8-parsing-");
        documentRepository.saveAndFlush(new Document(
                kbId, "解析中.txt", kbId + "/解析中.txt", null, DocumentStatus.PARSING));

        mockMvc.perform(delete("/api/knowledge-bases/{kbId}", kbId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("该知识库有文档正在解析，请稍后再删除"));

        assertThat(knowledgeBaseRepository.findById(kbId)).isPresent();
    }

    @Test
    void deleteRejectsUnknownKnowledgeBase() throws Exception {
        mockMvc.perform(delete("/api/knowledge-bases/{kbId}", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("资源不存在"));
    }

    private long createKnowledgeBase(String prefix) {
        return knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, prefix + UUID.randomUUID(), "F8 知识库测试临时库")).getId();
    }

    private long countByKb(String table, long kbId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE knowledge_base_id = ?",
                Long.class, kbId);
        return count == null ? 0 : count;
    }

    private long countById(String table, long id) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE id = ?", Long.class, id);
        return count == null ? 0 : count;
    }

    private long countMessages(long sessionId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM chat_message WHERE session_id = ?",
                Long.class, sessionId);
        return count == null ? 0 : count;
    }
}
