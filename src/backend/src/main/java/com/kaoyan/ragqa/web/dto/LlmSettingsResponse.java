package com.kaoyan.ragqa.web.dto;

public record LlmSettingsResponse(
        String provider,
        String baseUrl,
        String model,
        String apiKeyMasked,
        boolean configured) {
}
