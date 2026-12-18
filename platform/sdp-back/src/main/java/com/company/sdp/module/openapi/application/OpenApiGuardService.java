package com.company.sdp.module.openapi.application;

import com.company.sdp.common.BizException;
import com.company.sdp.common.ErrorCode;
import com.company.sdp.module.openapi.entity.ApiCredential;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 迭代二（FR-06）开放 API 鉴权守卫：
 * 1) X-App-Key 凭据校验（状态、有效期）
 * 2) X-Timestamp 时间窗（默认 ±300s）+ X-Nonce 防重放
 * 3) HMAC-SHA256 验签：method
path
timestamp
nonce
sha256Hex(body)
 * 4) limit_qps 限流 + quota 配额计数
 * 5) X-Request-Id 幂等：成功响应缓存 24h，重复请求直接回放
 * Redis 可用时走 Redis（多实例共享），不可用时自动降级为进程内存储。
 */
@Slf4j
@Service
public class OpenApiGuardService {

    public static final String HEADER_APP_KEY = "X-App-Key";
    public static final String HEADER_TIMESTAMP = "X-Timestamp";
    public static final String HEADER_NONCE = "X-Nonce";
    public static final String HEADER_SIGNATURE = "X-Signature";
    public static final String HEADER_REQUEST_ID = "X-Request-Id";

    private final OpenApiCredentialService credentialService;
    private final StringRedisTemplate redisTemplate;
    private final boolean redisEnabled;
    private final long timestampSkewSeconds;
    private final long nonceTtlSeconds;
    private final long idempotencyTtlHours;

    private final Map<String, Long> localNonces = new ConcurrentHashMap<>();
    private final Map<String, QpsWindow> localQps = new ConcurrentHashMap<>();
    private final Map<String, CacheEntry> localIdempotent = new ConcurrentHashMap<>();
    private final AtomicLong lastCleanup = new AtomicLong(0);

    public OpenApiGuardService(OpenApiCredentialService credentialService,
                               @Qualifier("stringRedisTemplate") StringRedisTemplate redisTemplate,
                               @Value("${sdp.redis.enabled:true}") boolean redisEnabled,
                               @Value("${sdp.openapi.timestamp-skew-seconds:300}") long timestampSkewSeconds,
                               @Value("${sdp.openapi.nonce-ttl-seconds:300}") long nonceTtlSeconds,
                               @Value("${sdp.openapi.idempotency-ttl-hours:24}") long idempotencyTtlHours) {
        this.credentialService = credentialService;
        this.redisTemplate = redisTemplate;
        this.redisEnabled = redisEnabled;
        this.timestampSkewSeconds = timestampSkewSeconds;
        this.nonceTtlSeconds = nonceTtlSeconds;
        this.idempotencyTtlHours = idempotencyTtlHours;
    }

    /** 验签并完成限流/配额校验，通过后返回凭据；任何失败抛 BizException。 */
    public ApiCredential authenticate(HttpServletRequest request, byte[] body) {
        String appKey = request.getHeader(HEADER_APP_KEY);
        String timestamp = request.getHeader(HEADER_TIMESTAMP);
        String nonce = request.getHeader(HEADER_NONCE);
        String signature = request.getHeader(HEADER_SIGNATURE);
        if (!StringUtils.hasText(appKey) || !StringUtils.hasText(timestamp)
                || !StringUtils.hasText(nonce) || !StringUtils.hasText(signature)) {
            throw new BizException(ErrorCode.UNAUTHORIZED,
                    "缺少开放 API 签名请求头：" + HEADER_APP_KEY + " / " + HEADER_TIMESTAMP
                            + " / " + HEADER_NONCE + " / " + HEADER_SIGNATURE);
        }
        ApiCredential credential = credentialService.require(appKey);
        if (!"启用".equals(credential.getStatus())) {
            throw new BizException(ErrorCode.FORBIDDEN, "开放 API 凭据已停用：" + appKey);
        }
        if (credential.getExpireTime() != null && credential.getExpireTime().isBefore(java.time.LocalDateTime.now())) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "开放 API 凭据已过期：" + appKey);
        }
        long ts;
        try {
            ts = Long.parseLong(timestamp.trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "X-Timestamp 必须是毫秒级时间戳");
        }
        long now = System.currentTimeMillis();
        if (Math.abs(now - ts) > timestampSkewSeconds * 1000L) {
            throw new BizException(ErrorCode.UNAUTHORIZED,
                    "请求时间戳超出允许窗口（±" + timestampSkewSeconds + " 秒）");
        }
        if (!markNonce(appKey, nonce)) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "重复的 X-Nonce（疑似重放请求）");
        }
        String secret = credentialService.decryptSecret(credential);
        String expected = sign(secret, request.getMethod(), request.getRequestURI(), timestamp, nonce, body);
        if (!constantEquals(expected, signature.trim().toLowerCase())) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "签名校验失败：X-Signature 不匹配");
        }
        int limitQps = credential.getLimitQps() == null ? 10 : credential.getLimitQps();
        if (!allowQps(appKey, limitQps)) {
            throw new BizException(ErrorCode.RATE_LIMITED, "请求过于频繁，超出 QPS 限制：" + limitQps);
        }
        long quota = credential.getQuota() == null ? 0L : credential.getQuota();
        long used = credential.getQuotaUsed() == null ? 0L : credential.getQuotaUsed();
        if (quota > 0 && used >= quota) {
            throw new BizException(ErrorCode.RATE_LIMITED, "开放 API 调用配额已用尽（" + used + "/" + quota + "）");
        }
        credentialService.incrementQuotaUsed(appKey);
        return credential;
    }

    /** 签名规范：method\npath\ntimestamp\nnonce\nsha256Hex(body) 的 HMAC-SHA256 小写十六进制。 */
    public String sign(String secret, String method, String path, String timestamp, String nonce, byte[] body) {
        String bodyHash = sha256Hex(body == null ? new byte[0] : body);
        String canonical = String.join("\n",
                method == null ? "" : method.toUpperCase(),
                path == null ? "" : path,
                timestamp == null ? "" : timestamp,
                nonce == null ? "" : nonce,
                bodyHash);
        return hmacSha256Hex(secret, canonical);
    }

    // ---------------- 幂等缓存 ----------------

    public String findIdempotent(String appKey, String requestId) {
        if (!StringUtils.hasText(requestId)) {
            return null;
        }
        String key = "sdp:openapi:idem:" + appKey + ":" + requestId;
        if (redisEnabled) {
            try {
                String cached = redisTemplate.opsForValue().get(key);
                if (cached != null) {
                    return cached;
                }
            } catch (Exception e) {
                log.warn("读取开放 API 幂等缓存失败，降级本地缓存 key={}", key, e);
            }
        }
        CacheEntry entry = localIdempotent.get(key);
        if (entry == null) {
            return null;
        }
        if (entry.expireAt < System.currentTimeMillis()) {
            localIdempotent.remove(key);
            return null;
        }
        return entry.value;
    }

    public void saveIdempotent(String appKey, String requestId, String responseJson) {
        if (!StringUtils.hasText(requestId) || responseJson == null) {
            return;
        }
        String key = "sdp:openapi:idem:" + appKey + ":" + requestId;
        long ttlSeconds = Math.max(1, idempotencyTtlHours * 3600);
        if (redisEnabled) {
            try {
                redisTemplate.opsForValue().set(key, responseJson, Duration.ofSeconds(ttlSeconds));
                return;
            } catch (Exception e) {
                log.warn("写入开放 API 幂等缓存失败，降级本地缓存 key={}", key, e);
            }
        }
        cleanupLocal();
        localIdempotent.put(key, new CacheEntry(responseJson, System.currentTimeMillis() + ttlSeconds * 1000));
    }

    // ---------------- 内部实现 ----------------

    private boolean markNonce(String appKey, String nonce) {
        String key = "sdp:openapi:nonce:" + appKey + ":" + nonce;
        if (redisEnabled) {
            try {
                Boolean ok = redisTemplate.opsForValue()
                        .setIfAbsent(key, "1", Duration.ofSeconds(Math.max(1, nonceTtlSeconds)));
                if (ok != null) {
                    return ok;
                }
            } catch (Exception e) {
                log.warn("Nonce 防重放写入 Redis 失败，降级本地缓存 key={}", key, e);
            }
        }
        cleanupLocal();
        long now = System.currentTimeMillis();
        long expireAt = now + Math.max(1, nonceTtlSeconds) * 1000;
        Long existing = localNonces.putIfAbsent(key, expireAt);
        if (existing == null) {
            return true;
        }
        if (existing < now) {
            return localNonces.replace(key, existing, expireAt);
        }
        return false;
    }

    private boolean allowQps(String appKey, int limitQps) {
        long second = System.currentTimeMillis() / 1000;
        String key = "sdp:openapi:qps:" + appKey + ":" + second;
        if (redisEnabled) {
            try {
                Long count = redisTemplate.opsForValue().increment(key);
                if (count != null && count == 1L) {
                    redisTemplate.expire(key, Duration.ofSeconds(2));
                }
                if (count != null) {
                    return count <= limitQps;
                }
            } catch (Exception e) {
                log.warn("开放 API QPS 计数 Redis 失败，降级本地计数 key={}", key, e);
            }
        }
        cleanupLocal();
        QpsWindow window = localQps.compute(key, (k, old) -> {
            if (old == null || old.second != second) {
                return new QpsWindow(second, 1);
            }
            return new QpsWindow(second, old.count + 1);
        });
        return window.count <= limitQps;
    }

    private void cleanupLocal() {
        long now = System.currentTimeMillis();
        long prev = lastCleanup.get();
        if (now - prev < 5000 || !lastCleanup.compareAndSet(prev, now)) {
            return;
        }
        localNonces.entrySet().removeIf(e -> e.getValue() < now);
        localIdempotent.entrySet().removeIf(e -> e.getValue().expireAt < now);
        long currentSecond = now / 1000;
        localQps.entrySet().removeIf(e -> e.getValue().second < currentSecond - 1);
    }

    private boolean constantEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return toHex(md.digest(data));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    public static String hmacSha256Hex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return toHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 计算失败", e);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private record CacheEntry(String value, long expireAt) {
    }

    private record QpsWindow(long second, int count) {
    }
}
