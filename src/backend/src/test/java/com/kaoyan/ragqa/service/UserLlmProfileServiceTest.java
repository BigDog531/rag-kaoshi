package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.repository.LlmModelProfileRepository;
import com.kaoyan.ragqa.service.llm.LlmConnectivityTester;
import com.kaoyan.ragqa.web.dto.LlmProfileRequest;
import com.kaoyan.ragqa.web.dto.LlmProfileResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

/** 多档案：首个自动默认、Key 只回掩码、默认不可删、越权 404、内网地址拒绝。 */
@SpringBootTest
@Transactional
class UserLlmProfileServiceTest {

    @Autowired
    private UserLlmProfileService service;

    @Autowired
    private LlmModelProfileRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private LlmConnectivityTester connectivityTester;

    private long otherUser;

    @BeforeEach
    void setUp() {
        repository.findAllOfUser(1L).forEach(repository::delete);
        otherUser = createUser();
    }

    @Test
    void firstProfileBecomesDefaultAndKeyIsMasked() {
        LlmProfileResponse created = service.create(1L, request("快模型", "sk-test-abcdef"));

        assertThat(created.isDefault()).isTrue();
        assertThat(created.apiKeyMasked()).isNotNull()
                .doesNotContain("test-abc")
                .endsWith("cdef");
        assertThat(service.list(1L)).extracting(LlmProfileResponse::name).containsExactly("快模型");
    }

    @Test
    void duplicateNameIsConflict() {
        service.create(1L, request("快模型", "sk-1"));

        assertThatThrownBy(() -> service.create(1L, request("快模型", "sk-2")))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("模型档案名称已存在");
    }

    @Test
    void defaultProfileCannotBeDeleted() {
        LlmProfileResponse created = service.create(1L, request("快模型", "sk-1"));

        assertThatThrownBy(() -> service.delete(1L, created.id()))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("默认档案不能删除");
    }

    @Test
    void setDefaultMovesFlagExclusively() {
        LlmProfileResponse first = service.create(1L, request("快模型", "sk-1"));
        LlmProfileResponse second = service.create(1L, request("推理模型", "sk-2"));

        service.setDefault(1L, second.id());

        assertThat(service.list(1L))
                .filteredOn(LlmProfileResponse::isDefault)
                .extracting(LlmProfileResponse::id)
                .containsExactly(second.id());
        assertThat(service.list(1L))
                .filteredOn(item -> item.id().equals(first.id()))
                .extracting(LlmProfileResponse::isDefault)
                .containsExactly(false);
    }

    @Test
    void privateBaseUrlIsRejected() {
        assertThatThrownBy(() -> service.create(1L,
                new LlmProfileRequest("内网", "openai", "http://127.0.0.1:8080/v1",
                        "deepseek-chat", "sk-1", null, null)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("内网");
    }

    @Test
    void crossUserAccessIsNotFound() {
        LlmProfileResponse created = service.create(1L, request("快模型", "sk-1"));

        assertThatThrownBy(() -> service.setDefault(otherUser, created.id()))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("模型档案不存在");
    }

    @Test
    void runsConnectivityCheckBeforeSaving() {
        service.create(1L, request("快模型", "sk-test-abcdef"));

        verify(connectivityTester).verify("https://api.deepseek.com",
                "sk-test-abcdef", "deepseek-chat");
    }

    @Test
    void failedConnectivityCheckRejectsSave() {
        doThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "模型连通性测试失败：API Key 无效"))
                .when(connectivityTester).verify(anyString(), anyString(), anyString());

        assertThatThrownBy(() -> service.create(1L, request("快模型", "sk-bad")))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("连通性测试失败");
    }

    private static LlmProfileRequest request(String name, String apiKey) {
        return new LlmProfileRequest(name, "deepseek", "https://api.deepseek.com",
                "deepseek-chat", apiKey, null, null);
    }

    private long createUser() {
        String username = "profile_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        return jdbcTemplate.queryForObject("""
                INSERT INTO app_user (username, password_hash, display_name, role)
                VALUES (?, '!', '档案测试用户', 'USER')
                RETURNING id
                """, Long.class, username);
    }
}
