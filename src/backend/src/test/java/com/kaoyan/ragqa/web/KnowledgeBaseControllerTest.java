package com.kaoyan.ragqa.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 知识库列表接口集成测试：验证 F1 种子数据能被前端读到。
 */
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeBaseControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void listReturnsSeededKnowledgeBases() throws Exception {
        mockMvc.perform(get("/api/knowledge-bases"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].name", containsInAnyOrder("考研408", "考研金融")))
                .andExpect(jsonPath("$[0].id").isNumber());
    }
}
