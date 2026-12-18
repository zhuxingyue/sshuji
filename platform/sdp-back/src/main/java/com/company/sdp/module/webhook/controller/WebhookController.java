package com.company.sdp.module.webhook.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.webhook.application.WebhookService;
import com.company.sdp.module.webhook.entity.WebhookDelivery;
import com.company.sdp.module.webhook.entity.WebhookSubscription;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 迭代二（FR-06/结果订阅）：Webhook 订阅、投递记录、人工补偿重试与连通性测试（webhook:manage）。
 */
@RestController
@RequestMapping("/api/v1/webhooks")
@RequiredArgsConstructor
public class WebhookController {

    private final WebhookService webhookService;

    @GetMapping("/subscriptions")
    @PreAuthorize("hasAuthority('webhook:manage')")
    public R<List<WebhookSubscription>> subscriptions() {
        return R.ok(webhookService.subscriptions());
    }

    @PostMapping("/subscriptions")
    @PreAuthorize("hasAuthority('webhook:manage')")
    public R<WebhookSubscription> create(@RequestBody WebhookSubscription input) {
        return R.ok(webhookService.create(input));
    }

    @PutMapping("/subscriptions/{id}")
    @PreAuthorize("hasAuthority('webhook:manage')")
    public R<WebhookSubscription> update(@PathVariable String id, @RequestBody WebhookSubscription patch) {
        return R.ok(webhookService.update(id, patch));
    }

    @PostMapping("/subscriptions/{id}/toggle")
    @PreAuthorize("hasAuthority('webhook:manage')")
    public R<WebhookSubscription> toggle(@PathVariable String id, @RequestParam boolean enabled) {
        return R.ok(webhookService.toggle(id, enabled));
    }

    @PostMapping("/subscriptions/{id}/reset-secret")
    @PreAuthorize("hasAuthority('webhook:manage')")
    public R<WebhookSubscription> resetSecret(@PathVariable String id) {
        return R.ok(webhookService.resetSecret(id));
    }

    @PostMapping("/subscriptions/{id}/test")
    @PreAuthorize("hasAuthority('webhook:manage')")
    public R<Map<String, Object>> test(@PathVariable String id) {
        return R.ok(webhookService.testSubscription(id));
    }

    @DeleteMapping("/subscriptions/{id}")
    @PreAuthorize("hasAuthority('webhook:manage')")
    public R<Void> delete(@PathVariable String id) {
        webhookService.delete(id);
        return R.ok();
    }

    @GetMapping("/deliveries")
    @PreAuthorize("hasAuthority('webhook:manage')")
    public R<PageResult<WebhookDelivery>> deliveries(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(required = false) String subId,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) String status) {
        return R.ok(webhookService.deliveries(page, Math.min(pageSize, 200), subId, eventType, status));
    }

    @PostMapping("/deliveries/{id}/retry")
    @PreAuthorize("hasAuthority('webhook:manage')")
    public R<WebhookDelivery> retry(@PathVariable String id) {
        return R.ok(webhookService.retryDelivery(id));
    }
}
