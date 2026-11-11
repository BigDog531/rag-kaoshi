package com.kaoyan.ragqa.service.llm;

import com.kaoyan.ragqa.entity.LlmUsage;
import com.kaoyan.ragqa.repository.LlmUsageRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 把一次调用写成 llm_usage 流水。
 * 用 REQUIRES_NEW：即使外层问答事务回滚，已经花掉的 token 也要留痕。
 */
@Service
public class LlmUsageRecorder {

    private static final int ERROR_MAX_LENGTH = 500;
    private static final BigDecimal MILLION = new BigDecimal("1000000");

    private final LlmUsageRepository repository;

    public LlmUsageRecorder(LlmUsageRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(LlmCallContext context,
                       ResolvedLlmConfig config,
                       ChatUsage usage,
                       int latencyMs,
                       boolean success,
                       String errorMessage) {
        insert(context, config, usage, latencyMs, success, errorMessage, false);
    }

    /** 缓存命中：0 token，但保留 provider/model/档案，便于统计命中率与省下的费用。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordCached(LlmCallContext context, ResolvedLlmConfig config) {
        insert(context, config, ChatUsage.empty(), 0, true, null, true);
    }

    private void insert(LlmCallContext context,
                        ResolvedLlmConfig config,
                        ChatUsage usage,
                        int latencyMs,
                        boolean success,
                        String errorMessage,
                        boolean cached) {
        LlmUsage row = new LlmUsage();
        row.setUserId(context.userId());
        row.setKnowledgeBaseId(context.knowledgeBaseId());
        row.setSessionId(context.sessionId());
        row.setProfileId(config.profileId());
        row.setProfileName(truncateProfileName(config.profileName()));
        row.setCallType(context.callType().name());
        LlmConfig llm = config.config();
        row.setProvider(llm.provider() == null ? "unknown" : llm.provider());
        row.setModel(llm.model() == null ? "unknown" : llm.model());
        row.setInputTokens(usage.inputTokens());
        row.setOutputTokens(usage.outputTokens());
        row.setEstimated(usage.estimated());
        row.setCached(cached);
        row.setSuccess(success);
        row.setLatencyMs(Math.max(0, latencyMs));
        row.setCost(costOf(usage, config, cached));
        row.setErrorMessage(truncate(errorMessage));
        repository.save(row);
    }

    /** 价格按「元/百万 token」；任一价格为空则不算钱，用量页显示“—”。 */
    public static BigDecimal costOf(ChatUsage usage, ResolvedLlmConfig config, boolean cached) {
        if (config.inputPrice() == null && config.outputPrice() == null) {
            return null;
        }
        if (cached) {
            return BigDecimal.ZERO.setScale(6);
        }
        BigDecimal total = BigDecimal.ZERO;
        if (config.inputPrice() != null) {
            total = total.add(config.inputPrice()
                    .multiply(BigDecimal.valueOf(usage.inputTokens())));
        }
        if (config.outputPrice() != null) {
            total = total.add(config.outputPrice()
                    .multiply(BigDecimal.valueOf(usage.outputTokens())));
        }
        return total.divide(MILLION, 6, RoundingMode.HALF_UP);
    }

    private static String truncateProfileName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return name.length() <= 50 ? name : name.substring(0, 50);
    }

    private static String truncate(String message) {
        if (message == null || message.isBlank()) {
            return null;
        }
        return message.length() <= ERROR_MAX_LENGTH ? message : message.substring(0, ERROR_MAX_LENGTH);
    }
}
