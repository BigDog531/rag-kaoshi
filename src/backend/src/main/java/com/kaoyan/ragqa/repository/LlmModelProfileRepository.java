package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.LlmModelProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface LlmModelProfileRepository extends JpaRepository<LlmModelProfile, Long> {

    /** 显式 JPQL：isDefault 这种名字交给方法名解析容易歧义。 */
    @Query("select p from LlmModelProfile p where p.userId = :userId order by p.isDefault desc, p.id asc")
    List<LlmModelProfile> findAllOfUser(@Param("userId") Long userId);

    Optional<LlmModelProfile> findByIdAndUserId(Long id, Long userId);

    @Query("select p from LlmModelProfile p where p.userId = :userId and p.isDefault = true")
    Optional<LlmModelProfile> findDefault(@Param("userId") Long userId);

    @Query("select p from LlmModelProfile p where p.userId = :userId order by p.id asc")
    List<LlmModelProfile> findAllOfUserOrderById(@Param("userId") Long userId);

    long countByUserId(Long userId);

    boolean existsByUserIdAndNameIgnoreCase(Long userId, String name);

    boolean existsByUserIdAndNameIgnoreCaseAndIdNot(Long userId, String name, Long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update LlmModelProfile p set p.isDefault = false where p.userId = :userId")
    int clearDefault(@Param("userId") Long userId);
}
