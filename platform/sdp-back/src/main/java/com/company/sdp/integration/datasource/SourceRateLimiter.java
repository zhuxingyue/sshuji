package com.company.sdp.integration.datasource;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 迭代五 M4.5 批次二：同源执行限流（进程内，按 sourceId 维度）。
 * 依据数据源配置的 rate_limit（每秒请求数）与 min_interval（最小间隔秒）串联同一数据源的采集调用，
 * 避免多个任务/多源绑定同时打满同一数据源；无配置时不做限制。
 */
@Slf4j
@Component
public class SourceRateLimiter {

    private static final long MAX_WAIT_MS = 60_000L;

    private static final class State {
        private long nextAllowedMs;
    }

    private final Map<String, State> states = new ConcurrentHashMap<>();

    /**
     * 申请一次调用许可：按间隔阻塞等待直到允许执行。
     * intervalMs = max(minInterval*1000, ceil(1000/rateLimit))。
     */
    public void acquire(String sourceId, int rateLimit, int minInterval) {
        if (!StringUtils.hasText(sourceId)) {
            return;
        }
        long intervalMs = intervalOf(rateLimit, minInterval);
        if (intervalMs <= 0) {
            return;
        }
        State state = states.computeIfAbsent(sourceId, k -> new State());
        synchronized (state) {
            long deadline = System.currentTimeMillis() + MAX_WAIT_MS;
            while (true) {
                long now = System.currentTimeMillis();
                long wait = state.nextAllowedMs - now;
                if (wait <= 0) {
                    state.nextAllowedMs = Math.max(now, state.nextAllowedMs) + intervalMs;
                    return;
                }
                if (now >= deadline) {
                    log.warn("数据源 {} 限流等待超时（{}ms），继续执行", sourceId, MAX_WAIT_MS);
                    state.nextAllowedMs = now + intervalMs;
                    return;
                }
                try {
                    state.wait(Math.min(wait, 1000L));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("等待数据源限流被中断：" + sourceId);
                }
            }
        }
    }

    static long intervalOf(int rateLimit, int minInterval) {
        long byInterval = minInterval > 0 ? minInterval * 1000L : 0L;
        long byRate = rateLimit > 0 ? (long) Math.ceil(1000.0 / rateLimit) : 0L;
        return Math.max(byInterval, byRate);
    }

    /** 重置限流状态（测试使用）。 */
    void reset() {
        states.clear();
    }
}
