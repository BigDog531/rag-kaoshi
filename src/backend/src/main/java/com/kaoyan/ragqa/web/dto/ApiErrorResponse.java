package com.kaoyan.ragqa.web.dto;

import org.slf4j.MDC;

import java.time.Instant;

/**
 * 统一错误响应体：前端只需读 message，排障靠 traceId 把响应和日志对上。
 * 所有非 2xx 响应都由 GlobalExceptionHandler（或限流过滤器）用这个结构返回。
 */
public record ApiErrorResponse(
        String code,
        String message,
        Instant timestamp,
        String path,
        String traceId) {

    /** MDC 中 traceId 的键：TraceIdFilter 写入，本类读取。 */
    public static final String TRACE_ID_MDC_KEY = "traceId";
    private static final String NO_TRACE = "no-trace";

    public static ApiErrorResponse of(int status, String message, String path) {
        return new ApiErrorResponse(
                codeFor(status), message, Instant.now(), path, currentTraceId());
    }

    /** 状态码 → 稳定的机器可读错误码；新增状态码时在这里补一行。 */
    private static String codeFor(int status) {
        return switch (status) {
            case 400 -> "VALIDATION_ERROR";
            case 401 -> "UNAUTHORIZED";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 405 -> "METHOD_NOT_ALLOWED";
            case 409 -> "CONFLICT";
            case 413 -> "PAYLOAD_TOO_LARGE";
            case 429 -> "RATE_LIMITED";
            case 500 -> "INTERNAL_ERROR";
            case 502 -> "BAD_GATEWAY";
            case 503 -> "SERVICE_UNAVAILABLE";
            default -> "HTTP_" + status;
        };
    }

    private static String currentTraceId() {
        String traceId = MDC.get(TRACE_ID_MDC_KEY);
        return traceId == null || traceId.isBlank() ? NO_TRACE : traceId;
    }
}
