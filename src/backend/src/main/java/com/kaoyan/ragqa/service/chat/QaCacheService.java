package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.config.CacheProperties;
import com.kaoyan.ragqa.repository.QaCacheRepository;
import com.kaoyan.ragqa.web.dto.CitationResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * 两级缓存：精确哈希（一字不差）→ 问题向量相似（同义问法）。
 *
 * 缓存是「加速器」而不是「依赖」：任何数据库 / 反序列化异常都按未命中处理，
 * 绝不让缓存故障把一次正常问答打成 500。
 */
@Service
public class QaCacheService {

    private static final Logger log = LoggerFactory.getLogger(QaCacheService.class);

    private final QaCacheRepository repository;
    private final CacheProperties properties;

    public QaCacheService(QaCacheRepository repository, CacheProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    /** 归一化：去首尾空白 + 连续空白压成一个空格；不改变语义。 */
    public static String normalize(String question) {
        if (question == null) {
            return "";
        }
        return question.strip().replaceAll("\\s+", " ");
    }

    public static String hash(String normalizedQuestion) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(normalizedQuestion.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        }
        catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", e);
        }
    }

    public Optional<CachedAnswer> findExact(CacheScope scope, String normalizedQuestion) {
        if (!properties.enabled() || normalizedQuestion == null || normalizedQuestion.isBlank()) {
            return Optional.empty();
        }
        try {
            return repository.findExact(scope, hash(normalizedQuestion))
                    .map(row -> toAnswer(row, 1.0, true));
        }
        catch (RuntimeException e) {
            log.warn("精确缓存查询失败，按未命中处理: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public Optional<CachedAnswer> findSimilar(CacheScope scope, float[] questionEmbedding) {
        if (!properties.enabled() || questionEmbedding == null) {
            return Optional.empty();
        }
        try {
            return repository.findSimilar(scope, questionEmbedding)
                    .filter(row -> row.score() >= properties.similarityThreshold())
                    .map(row -> toAnswer(row, row.score(), false));
        }
        catch (RuntimeException e) {
            log.warn("语义缓存查询失败，按未命中处理: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /** 生成成功后写入；失败只记日志，不能把已经拿到的回答吞掉。 */
    public void store(CacheScope scope,
                      String normalizedQuestion,
                      float[] questionEmbedding,
                      String answer,
                      List<CitationResponse> citations,
                      boolean grounded) {
        if (!properties.enabled()
                || normalizedQuestion == null || normalizedQuestion.isBlank()
                || questionEmbedding == null
                || answer == null || answer.isBlank()) {
            return;
        }
        try {
            repository.insert(scope, hash(normalizedQuestion), normalizedQuestion, questionEmbedding,
                    answer, CitationSupport.citationsJson(citations), grounded);
        }
        catch (RuntimeException e) {
            log.warn("缓存写入失败，不影响本次回答: {}", e.getMessage());
        }
    }

    public void recordHit(Long cacheId) {
        if (cacheId == null) {
            return;
        }
        try {
            repository.recordHit(cacheId);
        }
        catch (RuntimeException e) {
            log.warn("缓存命中计数失败，不影响本次回答: {}", e.getMessage());
        }
    }

    public int cleanup() {
        try {
            return repository.deleteOlderThan(properties.retentionDays());
        }
        catch (RuntimeException e) {
            log.warn("过期缓存清理失败: {}", e.getMessage());
            return 0;
        }
    }

    private static CachedAnswer toAnswer(QaCacheRepository.CacheRow row, double score, boolean exact) {
        return new CachedAnswer(
                row.id(),
                row.answer(),
                CitationSupport.parseCitations(row.citationsJson()),
                row.grounded(),
                score,
                exact);
    }
}
