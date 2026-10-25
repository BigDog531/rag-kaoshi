package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.Chunk;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 文本块 Repository：F1 阶段空接口。
 * F3/F4 写入 chunk、F5 检索向量时再用 @Query native SQL 扩展方法。
 */
public interface ChunkRepository extends JpaRepository<Chunk, Long> {
}
