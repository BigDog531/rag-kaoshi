package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.web.dto.ApiErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 请求链路标识：每个请求一个 traceId，写进 MDC 供日志格式读取，同时回写响应头方便前端排查。
 * 允许上游传入（如 Nginx 的 X-Trace-Id），但只接受白名单字符，避免日志注入。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String TRACE_ID_HEADER = "X-Trace-Id";
    private static final Pattern SAFE_TRACE_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String traceId = resolveTraceId(request.getHeader(TRACE_ID_HEADER));
        MDC.put(ApiErrorResponse.TRACE_ID_MDC_KEY, traceId);
        response.setHeader(TRACE_ID_HEADER, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            // 线程会被容器复用，必须清理，否则下一个请求会继承上一个 traceId
            MDC.remove(ApiErrorResponse.TRACE_ID_MDC_KEY);
        }
    }

    private static String resolveTraceId(String headerValue) {
        if (headerValue != null && SAFE_TRACE_ID.matcher(headerValue).matches()) {
            return headerValue;
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
