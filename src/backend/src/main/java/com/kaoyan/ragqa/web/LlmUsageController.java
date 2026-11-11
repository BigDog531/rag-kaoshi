package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.repository.LlmUsageQueryRepository;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.UsageRecordResponse;
import com.kaoyan.ragqa.web.dto.UsageSummaryResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** 用量页接口：只读当前登录用户的 token 流水。 */
@RestController
@RequestMapping("/api/usage")
public class LlmUsageController {

    private final LlmUsageQueryRepository queryRepository;

    public LlmUsageController(LlmUsageQueryRepository queryRepository) {
        this.queryRepository = queryRepository;
    }

    @GetMapping("/summary")
    public UsageSummaryResponse summary(@CurrentUser AuthUser user,
                                        @RequestParam(defaultValue = "7") int days) {
        if (days < 1 || days > 90) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "days 必须在 1 到 90 之间");
        }
        return queryRepository.summary(user.id(), days);
    }

    @GetMapping("/records")
    public List<UsageRecordResponse> records(@CurrentUser AuthUser user,
                                             @RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit 必须在 1 到 200 之间");
        }
        return queryRepository.recent(user.id(), limit);
    }
}
