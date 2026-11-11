package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.LlmUsage;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LlmUsageRepository extends JpaRepository<LlmUsage, Long> {
}
