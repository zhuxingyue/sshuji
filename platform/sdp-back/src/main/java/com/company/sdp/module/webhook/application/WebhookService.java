package com.company.sdp.module.webhook.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.common.PageResult;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m2source.infrastructure.CredentialCipher;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import com.company.sdp.module.monitor.application.AlertService;
import com.company.sdp.module.openapi.application.OpenApiGuardService;
import com.company.sdp.module.webhook.entity.WebhookDelivery;
import com.company.sdp.module.webhook.entity.WebhookSubscription;
import com.company.sdp.module.webhook.mapper.WebhookDeliveryMapper;
import com.company.sdp.module.webhook.mapper.WebhookSubscriptionMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 迭代二（FR-06/结果订阅）Webhook：订阅管理、result.ready 事件投递、HMAC 签名、
 * 指数退避重试、失败告警（ar_webhook_fail）与人工补偿重试。
 * 签名头：X-SDP-Signature = hex(HMAC_SHA256(secret, timestamp + "." + payload))。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WebhookService {

    public static final String EVENT_RESULT_READY = "result.ready";
    public static final String EVENT_TEST = "webhook.test";
    private static final Set<String> ALLOWED_EVENTS = Set.of(EVENT_RESULT_READY);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final WebhookSubscriptionMapper subscriptionMapper;
    private final WebhookDeliveryMapper deliveryMapper;
    private final CredentialCipher credentialCipher;
    private final AlertService alertService;
    private final AuditService auditService;
    private final UserMapper userMapper;
    private final ObjectMapper objectMapper;

    @Value("${sdp.webhook.max-attempts:5}")
    private int maxAttempts;
    @Value("${sdp.webhook.timeout-seconds:5}")
    private int timeoutSeconds;

    // ---------------- 订阅管理 ----------------

    public List<WebhookSubscription> subscriptions() {
        List<WebhookSubscription> list = subscriptionMapper.selectList(new LambdaQueryWrapper<WebhookSubscription>()
                .orderByDesc(WebhookSubscription::getCreateTime));
        var current = com.company.sdp.security.SecurityUtils.currentOrNull();
        if (current != null && !current.getRoles().contains("ROLE_ADMIN")) {
            list = list.stream().filter(s -> current.getUserId().equals(s.getOwnerId())).toList();
        }
        fillOwnerNames(list);
        list.forEach(this::desensitize);
        return list;
    }

    public WebhookSubscription create(WebhookSubscription input) {
        if (input == null || !StringUtils.hasText(input.getName())) {
            throw BizException.badRequest("订阅名称不能为空");
        }
        validateUrl(input.getUrl());
        String plainSecret = StringUtils.hasText(input.getSecretPlain())
                ? input.getSecretPlain().trim() : generateSecret();
        LocalDateTime now = LocalDateTime.now();
        WebhookSubscription sub = new WebhookSubscription();
        sub.setSubId(Ids.id("wh"));
        sub.setName(input.getName().trim());
        sub.setUrl(input.getUrl().trim());
        sub.setSecret(credentialCipher.encrypt(plainSecret));
        sub.setEvents(normalizeEvents(input.getEvents()));
        sub.setStatus(normalizeStatus(input.getStatus(), "启用"));
        sub.setOwnerId(com.company.sdp.security.SecurityUtils.userId());
        sub.setCreateTime(now);
        sub.setUpdateTime(now);
        subscriptionMapper.insert(sub);
        auditService.record("webhook", "subscription_create", sub.getSubId(),
                "创建 Webhook 订阅：" + sub.getName() + " → " + sub.getUrl() + "，事件 " + sub.getEvents());
        WebhookSubscription vo = desensitize(sub);
        vo.setSecretPlain(plainSecret);
        return vo;
    }

    public WebhookSubscription update(String subId, WebhookSubscription patch) {
        WebhookSubscription existing = requireSubscription(subId);
        com.company.sdp.security.SecurityUtils.assertOwnerOrAdmin(existing.getOwnerId(), "仅可维护本人创建的 Webhook 订阅");
        String name = patch != null && patch.getName() != null ? patch.getName().trim() : existing.getName();
        if (!StringUtils.hasText(name)) {
            throw BizException.badRequest("订阅名称不能为空");
        }
        String url = patch != null && patch.getUrl() != null ? patch.getUrl().trim() : existing.getUrl();
        validateUrl(url);
        String events = patch != null && patch.getEvents() != null ? normalizeEvents(patch.getEvents()) : existing.getEvents();
        String status = patch != null && StringUtils.hasText(patch.getStatus())
                ? normalizeStatus(patch.getStatus(), existing.getStatus()) : existing.getStatus();
        LocalDateTime now = LocalDateTime.now();
        subscriptionMapper.update(null, new LambdaUpdateWrapper<WebhookSubscription>()
                .eq(WebhookSubscription::getSubId, subId)
                .set(WebhookSubscription::getName, name)
                .set(WebhookSubscription::getUrl, url)
                .set(WebhookSubscription::getEvents, events)
                .set(WebhookSubscription::getStatus, status)
                .set(WebhookSubscription::getUpdateTime, now));
        existing.setName(name);
        existing.setUrl(url);
        existing.setEvents(events);
        existing.setStatus(status);
        existing.setUpdateTime(now);
        auditService.record("webhook", "subscription_update", subId, "更新 Webhook 订阅：" + name + " → " + url);
        return desensitize(existing);
    }

    public WebhookSubscription toggle(String subId, boolean enabled) {
        WebhookSubscription existing = requireSubscription(subId);
        com.company.sdp.security.SecurityUtils.assertOwnerOrAdmin(existing.getOwnerId(), "仅可维护本人创建的 Webhook 订阅");
        String status = enabled ? "启用" : "停用";
        subscriptionMapper.update(null, new LambdaUpdateWrapper<WebhookSubscription>()
                .eq(WebhookSubscription::getSubId, subId)
                .set(WebhookSubscription::getStatus, status)
                .set(WebhookSubscription::getUpdateTime, LocalDateTime.now()));
        existing.setStatus(status);
        auditService.record("webhook", "subscription_toggle", subId, (enabled ? "启用" : "停用") + " Webhook 订阅");
        return desensitize(existing);
    }

    public WebhookSubscription resetSecret(String subId) {
        WebhookSubscription existing = requireSubscription(subId);
        com.company.sdp.security.SecurityUtils.assertOwnerOrAdmin(existing.getOwnerId(), "仅可维护本人创建的 Webhook 订阅");
        String plainSecret = generateSecret();
        subscriptionMapper.update(null, new LambdaUpdateWrapper<WebhookSubscription>()
                .eq(WebhookSubscription::getSubId, subId)
                .set(WebhookSubscription::getSecret, credentialCipher.encrypt(plainSecret))
                .set(WebhookSubscription::getUpdateTime, LocalDateTime.now()));
        existing.setSecret(credentialCipher.encrypt(plainSecret));
        auditService.record("webhook", "subscription_reset_secret", subId, "重置 Webhook 签名密钥：" + existing.getName());
        WebhookSubscription vo = desensitize(existing);
        vo.setSecretPlain(plainSecret);
        return vo;
    }

    public void delete(String subId) {
        WebhookSubscription existing = requireSubscription(subId);
        com.company.sdp.security.SecurityUtils.assertOwnerOrAdmin(existing.getOwnerId(), "仅可维护本人创建的 Webhook 订阅");
        subscriptionMapper.deleteById(subId);
        deliveryMapper.delete(new LambdaQueryWrapper<WebhookDelivery>().eq(WebhookDelivery::getSubId, subId));
        auditService.record("webhook", "subscription_delete", subId, "删除 Webhook 订阅：" + existing.getName());
    }

    public WebhookSubscription requireSubscription(String subId) {
        WebhookSubscription sub = subscriptionMapper.selectById(subId);
        if (sub == null) {
            throw BizException.notFound("Webhook 订阅不存在：" + subId);
        }
        return sub;
    }

    // ---------------- 事件投递 ----------------

    /** 采集成功落库后发布 result.ready 事件（失败不阻断采集主流程）。 */
    public void publishResultReady(String demandId, String demandName, String jobId, String jobName,
                                   String batchNo, String traceId, int rowCount, int validCount,
                                   int duplicateCount, int invalidCount, BigDecimal qualityScore,
                                   boolean qualityPassed, LocalDateTime collectTime) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("demandId", demandId);
        data.put("demandName", demandName);
        data.put("jobId", jobId);
        data.put("jobName", jobName);
        data.put("batchNo", batchNo);
        data.put("traceId", traceId);
        data.put("rowCount", rowCount);
        data.put("validCount", validCount);
        data.put("duplicateCount", duplicateCount);
        data.put("invalidCount", invalidCount);
        data.put("qualityScore", qualityScore);
        data.put("qualityPassed", qualityPassed);
        data.put("collectTime", collectTime == null ? LocalDateTime.now().toString() : collectTime.toString());
        publish(EVENT_RESULT_READY, data);
    }

    public void publish(String eventType, Map<String, Object> data) {
        try {
            List<WebhookSubscription> subs = subscriptionMapper.selectList(new LambdaQueryWrapper<WebhookSubscription>()
                    .eq(WebhookSubscription::getStatus, "启用"));
            for (WebhookSubscription sub : subs) {
                if (!subscribed(sub, eventType)) {
                    continue;
                }
                try {
                    createAndDeliver(sub, eventType, data);
                } catch (Exception e) {
                    log.warn("Webhook 事件投递失败 subId={} event={}: {}", sub.getSubId(), eventType, e.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("Webhook 事件分发失败 event={}: {}", eventType, e.getMessage());
        }
    }

    private void createAndDeliver(WebhookSubscription sub, String eventType, Map<String, Object> data) {
        String deliveryId = Ids.id("wd");
        LocalDateTime now = LocalDateTime.now();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", eventType);
        payload.put("deliveryId", deliveryId);
        payload.put("timestamp", now.toString());
        if (data != null) {
            payload.putAll(data);
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("Webhook 负载序列化失败", e);
        }
        WebhookDelivery delivery = new WebhookDelivery();
        delivery.setDeliveryId(deliveryId);
        delivery.setSubId(sub.getSubId());
        delivery.setEventType(eventType);
        delivery.setPayload(json);
        delivery.setStatus("待投递");
        delivery.setAttemptCount(0);
        delivery.setMaxAttempts(maxAttempts <= 0 ? 5 : maxAttempts);
        // 首次立即投递；预留 120s 窗口避免定时轮询并发重复投递
        delivery.setNextRetryTime(now.plusSeconds(120));
        delivery.setCreateTime(now);
        delivery.setUpdateTime(now);
        deliveryMapper.insert(delivery);
        deliver(delivery, sub);
    }

    /** 定时轮询待投递/失败且到期的记录，指数退避重试，超过最大次数转「待人工处理」并告警。 */
    @Scheduled(initialDelayString = "${sdp.webhook.initial-delay-ms:15000}",
            fixedDelayString = "${sdp.webhook.poll-ms:10000}")
    public void pollDue() {
        LocalDateTime now = LocalDateTime.now();
        List<WebhookDelivery> due;
        try {
            due = deliveryMapper.selectList(new LambdaQueryWrapper<WebhookDelivery>()
                    .in(WebhookDelivery::getStatus, List.of("待投递", "失败"))
                    .and(w -> w.isNull(WebhookDelivery::getNextRetryTime)
                            .or().le(WebhookDelivery::getNextRetryTime, now))
                    .orderByAsc(WebhookDelivery::getCreateTime)
                    .last("limit 50"));
        } catch (Exception e) {
            log.warn("Webhook 轮询失败：{}", e.getMessage());
            return;
        }
        for (WebhookDelivery delivery : due) {
            try {
                WebhookSubscription sub = subscriptionMapper.selectById(delivery.getSubId());
                if (sub == null) {
                    delivery.setStatus("待人工处理");
                    delivery.setLastError("订阅不存在或已删除");
                    delivery.setNextRetryTime(null);
                    delivery.setUpdateTime(LocalDateTime.now());
                    deliveryMapper.updateById(delivery);
                    continue;
                }
                if (!"启用".equals(sub.getStatus())) {
                    delivery.setStatus("待人工处理");
                    delivery.setLastError("订阅已停用");
                    delivery.setNextRetryTime(null);
                    delivery.setUpdateTime(LocalDateTime.now());
                    deliveryMapper.updateById(delivery);
                    continue;
                }
                deliver(delivery, sub);
            } catch (Exception e) {
                log.warn("Webhook 轮询投递异常 deliveryId={}: {}", delivery.getDeliveryId(), e.getMessage());
            }
        }
    }

    private void deliver(WebhookDelivery delivery, WebhookSubscription sub) {
        LocalDateTime now = LocalDateTime.now();
        int attempt = (delivery.getAttemptCount() == null ? 0 : delivery.getAttemptCount()) + 1;
        int max = delivery.getMaxAttempts() == null || delivery.getMaxAttempts() <= 0
                ? (maxAttempts <= 0 ? 5 : maxAttempts) : delivery.getMaxAttempts();
        String payload = delivery.getPayload() == null ? "{}" : delivery.getPayload();
        Integer responseCode = null;
        String error = null;
        boolean ok = false;
        try {
            String secret = credentialCipher.decrypt(sub.getSecret());
            String timestamp = String.valueOf(System.currentTimeMillis());
            String signature = OpenApiGuardService.hmacSha256Hex(secret == null ? "" : secret,
                    timestamp + "." + payload);
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(timeoutSeconds)).build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(sub.getUrl()))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Content-Type", "application/json;charset=UTF-8")
                    .header("User-Agent", "SDP-Webhook/1.0")
                    .header("X-SDP-Event", delivery.getEventType())
                    .header("X-SDP-Delivery", delivery.getDeliveryId())
                    .header("X-SDP-Timestamp", timestamp)
                    .header("X-SDP-Signature", signature)
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            responseCode = response.statusCode();
            ok = responseCode >= 200 && responseCode < 300;
            if (!ok) {
                String body = response.body() == null ? "" : response.body();
                error = "HTTP " + responseCode + (body.isEmpty() ? "" : "：" + body);
            }
        } catch (Exception e) {
            error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
        delivery.setAttemptCount(attempt);
        delivery.setResponseCode(responseCode);
        delivery.setUpdateTime(now);
        if (ok) {
            delivery.setStatus("成功");
            delivery.setLastError(null);
            delivery.setNextRetryTime(null);
            delivery.setDeliveredTime(now);
            deliveryMapper.updateById(delivery);
            subscriptionMapper.update(null, new LambdaUpdateWrapper<WebhookSubscription>()
                    .eq(WebhookSubscription::getSubId, sub.getSubId())
                    .set(WebhookSubscription::getLastSuccessTime, now));
            return;
        }
        delivery.setLastError(truncate(error, 1000));
        if (attempt >= max) {
            delivery.setStatus("待人工处理");
            delivery.setNextRetryTime(null);
            deliveryMapper.updateById(delivery);
            alertService.raise("ar_webhook_fail", "P2",
                    "Webhook 订阅《" + sub.getName() + "》投递失败已达 " + max + " 次（事件 " + delivery.getEventType()
                            + "）：" + truncate(error, 200), null, null);
        } else {
            delivery.setStatus("失败");
            delivery.setNextRetryTime(now.plusSeconds(backoffSeconds(attempt)));
            deliveryMapper.updateById(delivery);
        }
    }

    private int backoffSeconds(int attempt) {
        long delay = 30L * (1L << Math.min(attempt - 1, 10));
        return (int) Math.min(600L, delay);
    }

    // ---------------- 投递记录 / 人工补偿 ----------------

    public PageResult<WebhookDelivery> deliveries(long page, long pageSize, String subId, String eventType, String status) {
        LambdaQueryWrapper<WebhookDelivery> q = new LambdaQueryWrapper<WebhookDelivery>()
                .eq(StringUtils.hasText(subId), WebhookDelivery::getSubId, subId)
                .eq(StringUtils.hasText(eventType), WebhookDelivery::getEventType, eventType)
                .eq(StringUtils.hasText(status), WebhookDelivery::getStatus, status)
                .orderByDesc(WebhookDelivery::getCreateTime);
        var current = com.company.sdp.security.SecurityUtils.currentOrNull();
        if (current != null && !current.getRoles().contains("ROLE_ADMIN")) {
            List<String> owned = subscriptionMapper.selectList(new LambdaQueryWrapper<WebhookSubscription>()
                            .select(WebhookSubscription::getSubId)
                            .eq(WebhookSubscription::getOwnerId, current.getUserId()))
                    .stream().map(WebhookSubscription::getSubId).toList();
            if (owned.isEmpty()) {
                return PageResult.empty(page, pageSize);
            }
            q.in(WebhookDelivery::getSubId, owned);
        }
        Page<WebhookDelivery> p = deliveryMapper.selectPage(new Page<>(page, pageSize), q);
        enrichSubscriptions(p.getRecords());
        return PageResult.of(p);
    }

    public WebhookDelivery retryDelivery(String deliveryId) {
        WebhookDelivery delivery = deliveryMapper.selectById(deliveryId);
        if (delivery == null) {
            throw BizException.notFound("Webhook 投递记录不存在：" + deliveryId);
        }
        WebhookSubscription sub = requireSubscription(delivery.getSubId());
        com.company.sdp.security.SecurityUtils.assertOwnerOrAdmin(sub.getOwnerId(), "仅可维护本人创建的 Webhook 订阅");
        if ("成功".equals(delivery.getStatus())) {
            throw BizException.conflict("该投递已成功，无需重试");
        }
        delivery.setStatus("待投递");
        delivery.setAttemptCount(0);
        delivery.setNextRetryTime(null);
        delivery.setLastError(null);
        delivery.setResponseCode(null);
        delivery.setUpdateTime(LocalDateTime.now());
        deliveryMapper.updateById(delivery);
        deliver(delivery, sub);
        auditService.record("webhook", "delivery_retry", deliveryId,
                "人工补偿重试 Webhook 投递：" + delivery.getEventType() + " → 状态 " + delivery.getStatus());
        return fillSubscription(delivery, sub);
    }

    public Map<String, Object> testSubscription(String subId) {
        WebhookSubscription sub = requireSubscription(subId);
        com.company.sdp.security.SecurityUtils.assertOwnerOrAdmin(sub.getOwnerId(), "仅可维护本人创建的 Webhook 订阅");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "这是一条 Webhook 测试事件");
        String deliveryId = Ids.id("wd");
        LocalDateTime now = LocalDateTime.now();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", EVENT_TEST);
        payload.put("deliveryId", deliveryId);
        payload.put("timestamp", now.toString());
        payload.putAll(data);
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("Webhook 负载序列化失败", e);
        }
        WebhookDelivery delivery = new WebhookDelivery();
        delivery.setDeliveryId(deliveryId);
        delivery.setSubId(subId);
        delivery.setEventType(EVENT_TEST);
        delivery.setPayload(json);
        delivery.setStatus("待投递");
        delivery.setAttemptCount(0);
        delivery.setMaxAttempts(1);
        delivery.setNextRetryTime(now.plusSeconds(120));
        delivery.setCreateTime(now);
        delivery.setUpdateTime(now);
        deliveryMapper.insert(delivery);
        deliver(delivery, sub);
        auditService.record("webhook", "subscription_test", subId,
                "测试 Webhook 订阅：" + sub.getName() + " → 状态 " + delivery.getStatus());
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("deliveryId", deliveryId);
        vo.put("ok", "成功".equals(delivery.getStatus()));
        vo.put("status", delivery.getStatus());
        vo.put("responseCode", delivery.getResponseCode());
        vo.put("error", delivery.getLastError());
        return vo;
    }

    // ---------------- 内部辅助 ----------------

    private boolean subscribed(WebhookSubscription sub, String eventType) {
        if (!StringUtils.hasText(sub.getEvents())) {
            return EVENT_RESULT_READY.equals(eventType);
        }
        try {
            List<String> events = objectMapper.readValue(sub.getEvents(), new TypeReference<List<String>>() {
            });
            return events.contains(eventType);
        } catch (Exception e) {
            return EVENT_RESULT_READY.equals(eventType);
        }
    }

    private String normalizeEvents(String raw) {
        Set<String> valid = new LinkedHashSet<>();
        if (StringUtils.hasText(raw)) {
            List<String> items = new ArrayList<>();
            String text = raw.trim();
            if (text.startsWith("[")) {
                try {
                    items = objectMapper.readValue(text, new TypeReference<List<String>>() {
                    });
                } catch (Exception e) {
                    throw BizException.badRequest("订阅事件必须是 JSON 数组");
                }
            } else {
                for (String s : text.split("[,;]")) {
                    items.add(s);
                }
            }
            for (String item : items) {
                if (!StringUtils.hasText(item)) {
                    continue;
                }
                String ev = item.trim().toLowerCase();
                if (!ALLOWED_EVENTS.contains(ev)) {
                    throw BizException.badRequest("不支持的订阅事件：" + item + "，可选值：" + ALLOWED_EVENTS);
                }
                valid.add(ev);
            }
        }
        if (valid.isEmpty()) {
            valid.add(EVENT_RESULT_READY);
        }
        try {
            return objectMapper.writeValueAsString(new ArrayList<>(valid));
        } catch (Exception e) {
            throw new IllegalStateException("订阅事件序列化失败", e);
        }
    }

    private String normalizeStatus(String status, String defaultStatus) {
        String s = StringUtils.hasText(status) ? status.trim() : defaultStatus;
        if (!"启用".equals(s) && !"停用".equals(s)) {
            throw BizException.badRequest("状态非法，可选值：启用/停用");
        }
        return s;
    }

    private void validateUrl(String url) {
        if (!StringUtils.hasText(url)) {
            throw BizException.badRequest("回调地址不能为空");
        }
        String trimmed = url.trim();
        if (trimmed.length() > 512) {
            throw BizException.badRequest("回调地址过长（≤512）");
        }
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            throw BizException.badRequest("回调地址必须以 http:// 或 https:// 开头");
        }
        try {
            URI uri = URI.create(trimmed);
            if (uri.getHost() == null) {
                throw BizException.badRequest("回调地址格式非法：" + trimmed);
            }
        } catch (IllegalArgumentException e) {
            throw BizException.badRequest("回调地址格式非法：" + trimmed);
        }
    }

    private void fillOwnerNames(List<WebhookSubscription> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        Set<String> ids = list.stream().map(WebhookSubscription::getOwnerId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Map<String, String> names = new LinkedHashMap<>();
        for (SysUser u : userMapper.selectBatchIds(ids)) {
            names.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername());
        }
        for (WebhookSubscription s : list) {
            s.setOwnerName(names.getOrDefault(s.getOwnerId(), s.getOwnerId()));
        }
    }

    private void enrichSubscriptions(List<WebhookDelivery> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        Set<String> ids = list.stream().map(WebhookDelivery::getSubId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Map<String, WebhookSubscription> subs = new LinkedHashMap<>();
        for (WebhookSubscription s : subscriptionMapper.selectBatchIds(ids)) {
            subs.put(s.getSubId(), s);
        }
        for (WebhookDelivery d : list) {
            WebhookSubscription s = subs.get(d.getSubId());
            if (s != null) {
                d.setSubscriptionName(s.getName());
                d.setSubscriptionUrl(s.getUrl());
            }
        }
    }

    private WebhookDelivery fillSubscription(WebhookDelivery delivery, WebhookSubscription sub) {
        if (sub != null) {
            delivery.setSubscriptionName(sub.getName());
            delivery.setSubscriptionUrl(sub.getUrl());
        }
        return delivery;
    }

    private WebhookSubscription desensitize(WebhookSubscription sub) {
        sub.setSecret(null);
        sub.setSecretPlain(null);
        return sub;
    }

    private String generateSecret() {
        byte[] buf = new byte[24];
        RANDOM.nextBytes(buf);
        return "whsec_" + HexFormat.of().formatHex(buf);
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
    }
}
