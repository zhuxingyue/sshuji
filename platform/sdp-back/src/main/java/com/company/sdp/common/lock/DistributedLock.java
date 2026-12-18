package com.company.sdp.common.lock;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 分布式锁：Redis 可用时走 SETNX+TTL，不可用时降级为进程内锁（单节点兜底）。
 * 降级只保证单实例互斥，多实例部署必须开启 sdp.redis.enabled。
 */
@Slf4j
@Component
public class DistributedLock {

    private final StringRedisTemplate redisTemplate;
    private final boolean redisEnabled;
    private final Map<String, LocalEntry> localLocks = new ConcurrentHashMap<>();

    public DistributedLock(@Qualifier("stringRedisTemplate") StringRedisTemplate redisTemplate,
                           @Value("${sdp.redis.enabled:false}") boolean redisEnabled) {
        this.redisTemplate = redisTemplate;
        this.redisEnabled = redisEnabled;
    }

    /** 返回锁令牌，null 表示获取失败。 */
    public String tryLock(String key, long ttlSeconds) {
        String token = UUID.randomUUID().toString();
        if (redisEnabled) {
            try {
                Boolean ok = redisTemplate.opsForValue().setIfAbsent(key, token, Duration.ofSeconds(ttlSeconds));
                return Boolean.TRUE.equals(ok) ? token : null;
            } catch (Exception e) {
                log.warn("Redis 加锁失败，降级进程内锁 key={}", key, e);
            }
        }
        long expireAt = System.currentTimeMillis() + ttlSeconds * 1000;
        LocalEntry entry = localLocks.compute(key, (k, old) -> {
            if (old == null || old.expireAt < System.currentTimeMillis()) {
                return new LocalEntry(token, expireAt);
            }
            return old;
        });
        return entry.token.equals(token) ? token : null;
    }

    public void unlock(String key, String token) {
        if (token == null) {
            return;
        }
        if (redisEnabled) {
            try {
                String current = redisTemplate.opsForValue().get(key);
                if (token.equals(current)) {
                    redisTemplate.delete(key);
                }
            } catch (Exception e) {
                log.warn("Redis 解锁失败 key={}", key, e);
            }
        }
        localLocks.computeIfPresent(key, (k, old) -> old.token.equals(token) ? null : old);
    }

    public boolean isRedisEnabled() {
        return redisEnabled;
    }

    private record LocalEntry(String token, long expireAt) {
    }
}
