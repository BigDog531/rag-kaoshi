package com.kaoyan.ragqa.web.dto;

import java.math.BigDecimal;

/** Key 只回掩码，明文永远不出后端。 */
public record LlmProfileResponse(
        Long id,
        String name,
        String provider,
        String baseUrl,
        String model,
        String apiKeyMasked,
        BigDecimal inputPrice,
        BigDecimal outputPrice,
        boolean enabled,
        boolean isDefault) {
}
