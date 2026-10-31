package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 知识库接口集成测试：列表（F1 种子数据）+ 新建（F8 多库管理）。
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

    @Test
    void listReturnsSeededKnowledgeBases() throws Exception {
        // 只断言种子库必须在列表里：开发库可能已有 F8 新建的库，不能断言"恰好两个"
        mockMvc.perform(get("/api/knowledge-bases"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", hasItems("考研408", "考研金融")))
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
        KnowledgeBase saved = knowledgeBaseRepository.findByName(name).orElseThrow();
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
                        .content("{\"name\":\"考研408\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("知识库名称已存在"));

        assertThat(knowledgeBaseRepository.count()).isEqualTo(before);
    }
}
