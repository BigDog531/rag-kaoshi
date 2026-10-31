package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.web.dto.CreateKnowledgeBaseRequest;
import com.kaoyan.ragqa.web.dto.KnowledgeBaseResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * 知识库服务：列表（F2 前端下拉框用）+ 新建（F8 多库管理用）。
 * 名称有数据库唯一约束，重名统一按 409 返回。
 */
@Service
public class KnowledgeBaseService {

    static final int NAME_MAX_CHARS = 100;
    static final int DESCRIPTION_MAX_CHARS = 1000;

    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public KnowledgeBaseService(KnowledgeBaseRepository knowledgeBaseRepository) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    public List<KnowledgeBaseResponse> listAll() {
        return knowledgeBaseRepository.findAll(Sort.by(Sort.Direction.ASC, "id")).stream()
                .map(kb -> new KnowledgeBaseResponse(kb.getId(), kb.getName(), kb.getDescription()))
                .toList();
    }

    @Transactional
    public KnowledgeBaseResponse create(CreateKnowledgeBaseRequest request) {
        String name = request == null || request.name() == null ? "" : request.name().strip();
        if (name.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "知识库名称不能为空");
        }
        if (name.length() > NAME_MAX_CHARS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "知识库名称不能超过 " + NAME_MAX_CHARS + " 字");
        }
        String description = request.description() == null ? null : request.description().strip();
        if (description != null && description.isEmpty()) {
            description = null;
        }
        if (description != null && description.length() > DESCRIPTION_MAX_CHARS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "知识库描述不能超过 " + DESCRIPTION_MAX_CHARS + " 字");
        }
        if (knowledgeBaseRepository.findByName(name).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "知识库名称已存在");
        }
        try {
            KnowledgeBase saved = knowledgeBaseRepository.saveAndFlush(
                    new KnowledgeBase(name, description));
            return new KnowledgeBaseResponse(
                    saved.getId(), saved.getName(), saved.getDescription());
        }
        catch (DataIntegrityViolationException e) {
            // 并发创建同名时唯一索引兜底：先查后写存在竞态，必须把数据库报错转成可读的 409
            throw new ResponseStatusException(HttpStatus.CONFLICT, "知识库名称已存在");
        }
    }
}
