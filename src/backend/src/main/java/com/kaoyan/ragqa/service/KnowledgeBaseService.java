package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.web.dto.KnowledgeBaseResponse;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 知识库服务：目前只提供列表（F2 前端下拉框用），元数据写入仍靠 Flyway 种子数据。
 */
@Service
public class KnowledgeBaseService {

    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public KnowledgeBaseService(KnowledgeBaseRepository knowledgeBaseRepository) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    public List<KnowledgeBaseResponse> listAll() {
        return knowledgeBaseRepository.findAll(Sort.by(Sort.Direction.ASC, "id")).stream()
                .map(kb -> new KnowledgeBaseResponse(kb.getId(), kb.getName(), kb.getDescription()))
                .toList();
    }
}
