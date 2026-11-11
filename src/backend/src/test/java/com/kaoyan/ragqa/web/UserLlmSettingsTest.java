package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.repository.LlmModelProfileRepository;
import com.kaoyan.ragqa.service.llm.LlmConfigResolver;
import com.kaoyan.ragqa.service.security.ApiKeyCipher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 个人 API Key：密文落库、页面只回掩码、留空保存沿用旧 Key、未配置时问答提示去设置。
 * 默认测试配置关闭了登录拦截，所以这里的「当前用户」固定是 admin(id=1)。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UserLlmSettingsTest {

    private static final String PLAINTEXT = "sk-test-abcdef";
    private static final String MASKED = "sk-****cdef";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private LlmModelProfileRepository profileRepository;

    @Autowired
    private LlmConfigResolver resolver;

    @Autowired
    private ApiKeyCipher cipher;

    @BeforeEach
    void clearConfig() {
        profileRepository.findAllOfUser(1L).forEach(profileRepository::delete);
    }

    @Test
    void unconfiguredUserIsToldToOpenSettings() throws Exception {
        mockMvc.perform(get("/api/llm/settings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(false));

        assertThatThrownBy(() -> resolver.resolve(1L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("API 设置");
    }

    @Test
    void savedKeyIsEncryptedInDatabaseAndOnlyMaskedInResponse() throws Exception {
        mockMvc.perform(put("/api/llm/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"deepseek\",\"baseUrl\":\"https://api.deepseek.com\","
                                + "\"model\":\"deepseek-chat\",\"apiKey\":\"" + PLAINTEXT + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.apiKeyMasked").value(MASKED))
                .andExpect(content().string(not(containsString(PLAINTEXT))));

        String stored = profileRepository.findDefault(1L).orElseThrow().getApiKeyCipher();
        assertThat(stored).isNotNull().isNotEqualTo(PLAINTEXT);
        assertThat(cipher.decrypt(stored)).isEqualTo(PLAINTEXT);

        // 解析器返回解密后的明文给调用方，但绝不进 HTTP 响应
        assertThat(resolver.resolve(1L).config().apiKey()).isEqualTo(PLAINTEXT);
    }

    @Test
    void blankApiKeyKeepsExistingKeyButAllowsChangingModel() throws Exception {
        mockMvc.perform(put("/api/llm/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"deepseek\",\"baseUrl\":\"https://api.deepseek.com\","
                                + "\"model\":\"deepseek-chat\",\"apiKey\":\"" + PLAINTEXT + "\"}"))
                .andExpect(status().isOk());
        String cipherBefore = profileRepository.findDefault(1L).orElseThrow().getApiKeyCipher();

        mockMvc.perform(put("/api/llm/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"zhipu\",\"baseUrl\":\"https://open.bigmodel.cn/api/paas/v4\","
                                + "\"model\":\"glm-4-flash\",\"apiKey\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("zhipu"))
                .andExpect(jsonPath("$.model").value("glm-4-flash"))
                .andExpect(jsonPath("$.apiKeyMasked").value(MASKED));

        String cipherAfter = profileRepository.findDefault(1L).orElseThrow().getApiKeyCipher();
        assertThat(cipherAfter).isEqualTo(cipherBefore);
        assertThat(cipher.decrypt(cipherAfter)).isEqualTo(PLAINTEXT);
    }

    @Test
    void firstSaveWithoutKeyIsRejected() throws Exception {
        mockMvc.perform(put("/api/llm/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"deepseek\",\"baseUrl\":\"https://api.deepseek.com\","
                                + "\"model\":\"deepseek-chat\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("首次配置必须填写你自己的 API Key"));
    }

    @Test
    void clearIsIdempotentAndLocksChatAgain() throws Exception {
        mockMvc.perform(put("/api/llm/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"deepseek\",\"baseUrl\":\"https://api.deepseek.com\","
                                + "\"model\":\"deepseek-chat\",\"apiKey\":\"" + PLAINTEXT + "\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/llm/settings")).andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/llm/settings")).andExpect(status().isNoContent());

        mockMvc.perform(get("/api/llm/settings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(false));
        assertThatThrownBy(() -> resolver.resolve(1L))
                .isInstanceOf(ResponseStatusException.class);
    }
}
