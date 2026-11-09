package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.ChatSessionJdbcRepository;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.web.dto.CreateKnowledgeBaseRequest;
import com.kaoyan.ragqa.web.dto.KnowledgeBaseResponse;
import com.kaoyan.ragqa.web.dto.UpdateKnowledgeBaseRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * 知识库服务：列表 / 新建 / 改名改描述 / 删除。
 * 名称有数据库唯一约束，重名统一按 409 返回。
 * 删除是破坏性操作：文档与分块随外键 CASCADE 删除，会话主动删除，上传目录在事务提交后清理
 * （先提交再删文件，避免回滚后文件已被误删）。
 */
@Service
public class KnowledgeBaseService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseService.class);

    static final int NAME_MAX_CHARS = 100;
    static final int DESCRIPTION_MAX_CHARS = 1000;

    /** 有文档正在排队或解析时禁止删库，避免后台任务写到已删的数据上。 */
    private static final List<DocumentStatus> BLOCKING_STATUSES =
            List.of(DocumentStatus.PENDING, DocumentStatus.PARSING);

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final DocumentRepository documentRepository;
    private final ChatSessionJdbcRepository chatSessionJdbcRepository;
    private final DocumentStorageService documentStorageService;
    private final KnowledgeBaseAccessService accessService;

    public KnowledgeBaseService(KnowledgeBaseRepository knowledgeBaseRepository,
                                DocumentRepository documentRepository,
                                ChatSessionJdbcRepository chatSessionJdbcRepository,
                                DocumentStorageService documentStorageService,
                                KnowledgeBaseAccessService accessService) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.documentRepository = documentRepository;
        this.chatSessionJdbcRepository = chatSessionJdbcRepository;
        this.documentStorageService = documentStorageService;
        this.accessService = accessService;
    }

    public List<KnowledgeBaseResponse> listAll(Long userId) {
        return knowledgeBaseRepository.findAllByUserIdOrderByIdAsc(userId).stream()
                .map(kb -> new KnowledgeBaseResponse(kb.getId(), kb.getName(), kb.getDescription()))
                .toList();
    }

    @Transactional
    public KnowledgeBaseResponse create(Long userId, CreateKnowledgeBaseRequest request) {
        String name = normalizeName(request == null ? null : request.name());
        String description = normalizeDescription(request == null ? null : request.description());
        if (knowledgeBaseRepository.findByNameAndUserId(name, userId).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "知识库名称已存在");
        }
        try {
            KnowledgeBase saved = knowledgeBaseRepository.saveAndFlush(
                    new KnowledgeBase(userId, name, description));
            return new KnowledgeBaseResponse(
                    saved.getId(), saved.getName(), saved.getDescription());
        }
        catch (DataIntegrityViolationException e) {
            // 并发创建同名时唯一索引兜底：先查后写存在竞态，必须把数据库报错转成可读的 409
            throw new ResponseStatusException(HttpStatus.CONFLICT, "知识库名称已存在");
        }
    }

    @Transactional
    public KnowledgeBaseResponse update(Long userId, Long kbId, UpdateKnowledgeBaseRequest request) {
        KnowledgeBase kb = accessService.requireOwnedKb(kbId, userId);
        String name = normalizeName(request == null ? null : request.name());
        String description = normalizeDescription(request == null ? null : request.description());
        knowledgeBaseRepository.findByNameAndUserId(name, userId)
                .filter(other -> !other.getId().equals(kbId))
                .ifPresent(other -> {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "知识库名称已存在");
                });
        kb.setName(name);
        kb.setDescription(description);
        try {
            knowledgeBaseRepository.saveAndFlush(kb);
        }
        catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "知识库名称已存在");
        }
        return new KnowledgeBaseResponse(kb.getId(), kb.getName(), kb.getDescription());
    }

    @Transactional
    public void delete(Long userId, Long kbId) {
        accessService.requireOwnedKb(kbId, userId);
        long blocking = documentRepository.countByKnowledgeBaseIdAndStatusIn(
                kbId, BLOCKING_STATUSES);
        if (blocking > 0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "该知识库有文档正在解析，请稍后再删除");
        }
        chatSessionJdbcRepository.deleteByKnowledgeBaseId(kbId);
        // document / chunk 由数据库外键 CASCADE 一并删除
        knowledgeBaseRepository.deleteById(kbId);
        knowledgeBaseRepository.flush();
        scheduleUploadDirDeletion(kbId);
    }

    /** 事务提交后再删磁盘文件；没有事务（例如直接调用）就立即删。 */
    private void scheduleUploadDirDeletion(Long kbId) {
        Runnable cleanup = () -> {
            try {
                documentStorageService.deleteKnowledgeBaseFiles(kbId);
            }
            catch (RuntimeException e) {
                log.warn("知识库 {} 上传目录清理失败: {}", kbId, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cleanup.run();
                }
            });
        }
        else {
            cleanup.run();
        }
    }

    private static String normalizeName(String raw) {
        String name = raw == null ? "" : raw.strip();
        if (name.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "知识库名称不能为空");
        }
        if (name.length() > NAME_MAX_CHARS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "知识库名称不能超过 " + NAME_MAX_CHARS + " 字");
        }
        return name;
    }

    private static String normalizeDescription(String raw) {
        String description = raw == null ? null : raw.strip();
        if (description != null && description.isEmpty()) {
            description = null;
        }
        if (description != null && description.length() > DESCRIPTION_MAX_CHARS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "知识库描述不能超过 " + DESCRIPTION_MAX_CHARS + " 字");
        }
        return description;
    }
}
