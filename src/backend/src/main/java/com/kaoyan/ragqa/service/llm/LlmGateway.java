package com.kaoyan.ragqa.service.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.function.Consumer;

/**
 * 统一大模型网关：业务代码只经过这里调用模型，保证每一次调用都被记账。
 * 入参用 ResolvedLlmConfig（档案 + 价格），费用在记账时一并算出。
 * 记账失败只记日志，绝不吞掉已经生成的回答。
 */
@Service
public class LlmGateway {

    private static final Logger log = LoggerFactory.getLogger(LlmGateway.class);

    private final ChatModel chatModel;
    private final LlmUsageRecorder usageRecorder;

    public LlmGateway(ChatModel chatModel, LlmUsageRecorder usageRecorder) {
        this.chatModel = chatModel;
        this.usageRecorder = usageRecorder;
    }

    public ChatResult chat(LlmCallContext context, ChatRequest request, ResolvedLlmConfig config) {
        long started = System.nanoTime();
        try {
            ChatResult result = ensureUsage(request, chatModel.chat(request, config.config()));
            record(context, config, result.usage(), elapsedMs(started), true, null);
            return result;
        }
        catch (RuntimeException ex) {
            record(context, config, TokenEstimator.estimateInput(request), elapsedMs(started), false, ex.getMessage());
            throw ex;
        }
    }

    public ChatResult chatStream(LlmCallContext context,
                                 ChatRequest request,
                                 ResolvedLlmConfig config,
                                 Consumer<String> onDelta) {
        long started = System.nanoTime();
        try {
            ChatResult result = ensureUsage(request, chatModel.chatStream(request, config.config(), onDelta));
            record(context, config, result.usage(), elapsedMs(started), true, null);
            return result;
        }
        catch (RuntimeException ex) {
            record(context, config, TokenEstimator.estimateInput(request), elapsedMs(started), false, ex.getMessage());
            throw ex;
        }
    }

    /**
     * 缓存命中也记一条流水：token 为 0、cached=true。
     * 这样「省了多少钱」在用量页能直接算出来，而不是靠用户脑补。
     */
    public void recordCached(LlmCallContext context, ResolvedLlmConfig config) {
        try {
            usageRecorder.recordCached(context, config);
        }
        catch (RuntimeException ex) {
            log.warn("缓存命中的流水写入失败，不影响本次回答: {}", ex.getMessage());
        }
    }

    private static ChatResult ensureUsage(ChatRequest request, ChatResult result) {
        if (result.usage() != null) {
            return result;
        }
        return new ChatResult(
                result.content(),
                result.model(),
                result.streamed(),
                TokenEstimator.estimateUsage(request, result.content()));
    }

    private void record(LlmCallContext context,
                        ResolvedLlmConfig config,
                        ChatUsage usage,
                        int latencyMs,
                        boolean success,
                        String errorMessage) {
        try {
            usageRecorder.record(context, config, usage, latencyMs, success, errorMessage);
        }
        catch (RuntimeException ex) {
            log.warn("token 记账失败，不影响本次回答: {}", ex.getMessage());
        }
    }

    private static int elapsedMs(long startedNanos) {
        return (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - startedNanos) / 1_000_000);
    }
}
