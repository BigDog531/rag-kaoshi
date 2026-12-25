package com.kaoyan.ragqa.web;

import tools.jackson.databind.ObjectMapper;
import com.kaoyan.ragqa.config.RateLimitProperties;
import com.kaoyan.ragqa.web.dto.ApiErrorResponse;
import io.github.bucket4j.Bucket;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 按客户端 IP 的令牌桶限流：普通接口与 AI 问答各一个桶，超限返回 429。
 *
 * 放在 TraceIdFilter 之后，429 响应也能带 traceId。
 * 单实例内存计数，重启清零、多实例不共享；本项目是本地单实例演示，够用。
 * 以后要多实例，把 ConcurrentHashMap 换成 Redis 存储即可，过滤逻辑不用动。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    /** 只有真正消耗 LLM 额度的接口单独给更小的配额；出题轮询、拆分、确认都不在此列。 */
    private static final Pattern AI_PATH = Pattern.compile(
            "^/api/knowledge-bases/\\d+/chat(?:/stream)?$|^/api/quiz/generate$|^/api/analysis$");
    /** 登录接口单独更小的配额，防暴力猜密码。 */
    private static final Pattern AUTH_PATH = Pattern.compile("^/api/auth/login$");
    private static final long IDLE_EVICT_MILLIS = Duration.ofMinutes(30).toMillis();
    /** @Scheduled 的参数必须是编译期常量，不能用 Duration.ofMinutes(10).toMillis()。 */
    private static final long EVICT_INTERVAL_MILLIS = 600_000L;

    private final RateLimitProperties properties;
    private final ObjectMapper objectMapper;
    private final List<IpCidr> trustedProxies;
    private final ConcurrentHashMap<String, IpLimit> limits = new ConcurrentHashMap<>();

    public RateLimitFilter(RateLimitProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.trustedProxies = IpCidr.parseList(properties.trustedProxies());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!properties.enabled() || !path.startsWith("/api/")) {
            filterChain.doFilter(request, response);
            return;
        }

        IpLimit limit = limits.computeIfAbsent(clientIp(request), ignored -> new IpLimit(properties));
        limit.touch();

        Bucket bucket = AUTH_PATH.matcher(path).matches() ? limit.authBucket
                : AI_PATH.matcher(path).matches() ? limit.aiBucket
                : limit.normalBucket;
        if (bucket.tryConsume(1)) {
            filterChain.doFilter(request, response);
            return;
        }

        reject(request, response);
    }

    private void reject(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setStatus(429);
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Retry-After", "60");
        ApiErrorResponse body = ApiErrorResponse.of(429, "请求过于频繁，请稍后再试", request.getRequestURI());
        objectMapper.writeValue(response.getWriter(), body);
    }

    /**
     * 取真实客户端 IP：
     * <ol>
     *   <li>直连来源（getRemoteAddr）不在可信代理列表里 → 直接用直连 IP，完全忽略 X-Forwarded-For，
     *       客户端伪造请求头也换不到新桶；</li>
     *   <li>直连来源是可信代理（如 Compose 里的 nginx）→ 从 X-Forwarded-For 右侧往左找第一个
     *       非可信代理地址。nginx 用 $proxy_add_x_forwarded_for 把真实客户端追加在最右，
     *       客户端自己塞在前面的伪造段会被跳过，不会用来分桶。</li>
     * </ol>
     */
    private String clientIp(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (!isTrustedProxy(remote)) {
            return remote;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank()) {
            return remote;
        }
        String fallback = remote;
        String[] parts = forwarded.split(",");
        for (int i = parts.length - 1; i >= 0; i--) {
            String candidate = parts[i].trim();
            if (candidate.isEmpty()) {
                continue;
            }
            if (!isTrustedProxy(candidate)) {
                return candidate;
            }
            fallback = candidate;
        }
        // 整条链都是可信代理时退回到最左端（发起请求的那一跳）
        return fallback;
    }

    private boolean isTrustedProxy(String ip) {
        for (IpCidr cidr : trustedProxies) {
            if (cidr.matches(ip)) {
                return true;
            }
        }
        return false;
    }

    /** 定期清掉长时间没访问的 IP，避免内存随历史访客无限增长。 */
    @Scheduled(fixedDelay = EVICT_INTERVAL_MILLIS)
    void evictStaleEntries() {
        long cutoff = System.currentTimeMillis() - IDLE_EVICT_MILLIS;
        limits.entrySet().removeIf(entry -> entry.getValue().lastSeenMillis < cutoff);

        int overflow = limits.size() - properties.maxTrackedIps();
        if (overflow > 0) {
            limits.entrySet().stream()
                    .sorted(Comparator.comparingLong(entry -> entry.getValue().lastSeenMillis))
                    .limit(overflow)
                    .map(Map.Entry::getKey)
                    .toList()
                    .forEach(limits::remove);
        }
    }

    private static final class IpLimit {
        private final Bucket normalBucket;
        private final Bucket aiBucket;
        private final Bucket authBucket;
        private volatile long lastSeenMillis;

        private IpLimit(RateLimitProperties properties) {
            this.normalBucket = newBucket(properties.defaultPerMinute());
            this.aiBucket = newBucket(properties.aiPerMinute());
            this.authBucket = newBucket(properties.authPerMinute());
            this.lastSeenMillis = System.currentTimeMillis();
        }

        private static Bucket newBucket(int permitsPerMinute) {
            return Bucket.builder()
                    .addLimit(limit -> limit.capacity(permitsPerMinute)
                            .refillGreedy(permitsPerMinute, Duration.ofMinutes(1)))
                    .build();
        }

        private void touch() {
            this.lastSeenMillis = System.currentTimeMillis();
        }
    }
}
