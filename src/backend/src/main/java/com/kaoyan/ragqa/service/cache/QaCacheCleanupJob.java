package com.kaoyan.ragqa.service.cache;

import com.kaoyan.ragqa.service.chat.QaCacheService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 缓存不做版本切换时的大批量删除，只按最后活动时间每天清一次。
 * 单机项目不需要分布式锁；多实例部署时重复删除同一个条件是幂等的。
 */
@Component
public class QaCacheCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(QaCacheCleanupJob.class);

    private final QaCacheService cacheService;

    public QaCacheCleanupJob(QaCacheService cacheService) {
        this.cacheService = cacheService;
    }

    @Scheduled(cron = "0 30 3 * * *")
    public void cleanup() {
        int deleted = cacheService.cleanup();
        if (deleted > 0) {
            log.info("已清理过期问答缓存 {} 条", deleted);
        }
    }
}
