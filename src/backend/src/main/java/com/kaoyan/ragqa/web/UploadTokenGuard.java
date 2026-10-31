package com.kaoyan.ragqa.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * 写操作口令守卫（F8）。
 *
 * 公开站点口径是“只读公开、上传限白名单”：上传、重解析、删除、建库都属于写操作，
 * 统一要求请求头 X-Upload-Token。配置为空（本地开发默认）时完全放行，保持既有测试与用法不变。
 */
@Component
public class UploadTokenGuard {

    public static final String HEADER = "X-Upload-Token";

    private final String expectedToken;

    public UploadTokenGuard(@Value("${app.upload.token:}") String expectedToken) {
        this.expectedToken = expectedToken == null ? "" : expectedToken.strip();
    }

    public void require(String providedToken) {
        if (expectedToken.isEmpty()) {
            return;
        }
        if (providedToken == null || !expectedToken.equals(providedToken.strip())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "上传口令缺失或错误");
        }
    }
}
