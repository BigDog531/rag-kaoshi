package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.UserSession;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;

public interface UserSessionRepository extends JpaRepository<UserSession, Long> {

    Optional<UserSession> findByTokenHash(String tokenHash);

    void deleteByTokenHash(String tokenHash);

    long deleteByExpiresAtBefore(Instant cutoff);

    void deleteByUserId(Long userId);
}
