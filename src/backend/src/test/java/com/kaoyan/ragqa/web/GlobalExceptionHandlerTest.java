package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.web.dto.ApiErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 纯单测：不启动 Spring、不连库，只验证异常处理方法本身。
 * MockMvc 无法模拟 Tomcat 级 multipart 超限，这条路径只能直接调方法。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void maxUploadSizeReturnsUnifiedPayloadTooLarge() {
        MockHttpServletRequest request = request("POST", "/api/knowledge-bases/1/documents");
        ResponseEntity<ApiErrorResponse> response = handler.handleMaxUploadSize(
                new MaxUploadSizeExceededException(21L * 1024 * 1024), request);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getBody().code()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(response.getBody().message()).isEqualTo("文件过大：普通文档上限 20MB，备份包上限 200MB");
        assertThat(response.getBody().path()).isEqualTo("/api/knowledge-bases/1/documents");
        assertThat(response.getBody().timestamp()).isNotNull();
        assertThat(response.getBody().traceId()).isEqualTo("no-trace");
    }

    @Test
    void responseStatusExceptionKeepsStatusAndReason() {
        MockHttpServletRequest request = request("GET", "/api/knowledge-bases/999999/documents");
        ResponseEntity<ApiErrorResponse> response = handler.handleResponseStatus(
                new ResponseStatusException(HttpStatus.NOT_FOUND, "知识库不存在: 999999"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().code()).isEqualTo("NOT_FOUND");
        assertThat(response.getBody().message()).isEqualTo("知识库不存在: 999999");
    }

    @Test
    void missingParameterReturnsValidationError() {
        MockHttpServletRequest request = request("POST", "/api/knowledge-bases/1/documents");
        ResponseEntity<ApiErrorResponse> response = handler.handleBadRequest(
                new MissingServletRequestParameterException("file", "MultipartFile"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().code()).isEqualTo("VALIDATION_ERROR");
        assertThat(response.getBody().message()).isEqualTo("请求参数不合法");
    }

    @Test
    void methodNotSupportedReturns405() {
        MockHttpServletRequest request = request("PATCH", "/api/knowledge-bases");
        ResponseEntity<ApiErrorResponse> response = handler.handleMethodNotSupported(
                new HttpRequestMethodNotSupportedException("PATCH"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getBody().code()).isEqualTo("METHOD_NOT_ALLOWED");
        assertThat(response.getBody().message()).isEqualTo("请求方法不支持");
    }

    @Test
    void unexpectedExceptionHidesImplementationDetails() {
        MockHttpServletRequest request = request("GET", "/api/knowledge-bases");
        ResponseEntity<ApiErrorResponse> response = handler.handleUnexpected(
                new IllegalStateException("数据库连接池已耗尽"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().code()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.getBody().message())
                .isEqualTo("服务器内部错误")
                .doesNotContain("数据库连接池已耗尽");
    }

    private static MockHttpServletRequest request(String method, String uri) {
        return new MockHttpServletRequest(method, uri);
    }
}
