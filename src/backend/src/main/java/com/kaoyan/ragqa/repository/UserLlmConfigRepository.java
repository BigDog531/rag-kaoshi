package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.UserLlmConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserLlmConfigRepository extends JpaRepository<UserLlmConfig, Long> {
}
