package com.kaoyan.ragqa.service.chat;

import com.kaoyan.ragqa.config.CacheProperties;
import com.kaoyan.ragqa.repository.QaCacheRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 缓存是加速器：阈值边界要准，仓储故障必须降级为「未命中」而不是 500。 */
class QaCacheServiceTest {

    private static final CacheScope SCOPE = new CacheScope(1L, 2L, "deepseek-chat", "1", 0L);

    private final QaCacheRepository repository = mock(QaCacheRepository.class);
    private final QaCacheService service = new QaCacheService(
            repository, new CacheProperties(true, 0.95, 30));

    @Test
    void normalizesWhitespaceAndHashesDeterministically() {
        assertThat(QaCacheService.normalize("  什么是   CSMA/CD？ ")).isEqualTo("什么是 CSMA/CD？");
        assertThat(QaCacheService.normalize(null)).isEmpty();
        String hash = QaCacheService.hash("什么是 CSMA/CD？");
        assertThat(hash).hasSize(64).isEqualTo(QaCacheService.hash("什么是 CSMA/CD？"));
    }

    @Test
    void exactMissWhenDisabledDoesNotTouchRepository() {
        QaCacheService disabled = new QaCacheService(
                repository, new CacheProperties(false, 0.95, 30));

        assertThat(disabled.findExact(SCOPE, "问题")).isEmpty();
        assertThat(disabled.findSimilar(SCOPE, new float[] {1f})).isEmpty();
        verify(repository, never()).findExact(any(), anyString());
    }

    @Test
    void repositoryFailureDegradesToMiss() {
        when(repository.findExact(any(), anyString())).thenThrow(new IllegalStateException("db down"));
        when(repository.findSimilar(any(), any())).thenThrow(new IllegalStateException("db down"));

        assertThat(service.findExact(SCOPE, "问题")).isEmpty();
        assertThat(service.findSimilar(SCOPE, new float[] {1f})).isEmpty();
        assertThatCode(() -> service.store(SCOPE, "问题", new float[] {1f}, "答案", List.of(), true))
                .doesNotThrowAnyException();
        assertThatCode(() -> service.recordHit(1L)).doesNotThrowAnyException();
        assertThat(service.cleanup()).isZero();
    }

    @Test
    void similarHitRequiresScoreAtLeastThreshold() {
        when(repository.findSimilar(any(), any())).thenReturn(Optional.of(row(0.95)));
        assertThat(service.findSimilar(SCOPE, new float[] {1f})).isPresent()
                .get().extracting(CachedAnswer::score).isEqualTo(0.95);

        when(repository.findSimilar(any(), any())).thenReturn(Optional.of(row(0.9499)));
        assertThat(service.findSimilar(SCOPE, new float[] {1f})).isEmpty();
    }

    @Test
    void storeSkipsBlankAnswer() {
        service.store(SCOPE, "问题", new float[] {1f}, "  ", List.of(), true);

        verify(repository, never()).insert(any(), anyString(), anyString(), any(), anyString(), anyString(), any(Boolean.class));
    }

    private static QaCacheRepository.CacheRow row(double score) {
        return new QaCacheRepository.CacheRow(
                1L, "问题", "答案", "[]", true, score);
    }
}
