package com.company.sdp.module.monitor.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import com.company.sdp.module.monitor.application.AlertNotifyService;
import com.company.sdp.module.monitor.application.AlertRuleService;
import com.company.sdp.module.monitor.application.AlertService;
import com.company.sdp.module.monitor.application.AlertSilenceService;
import com.company.sdp.module.monitor.entity.AlertNotifyLog;
import com.company.sdp.module.monitor.entity.AlertRecord;
import com.company.sdp.module.monitor.entity.AlertRule;
import com.company.sdp.module.monitor.entity.AlertSilence;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/alerts")
@RequiredArgsConstructor
public class AlertController {

    private final AlertService alertService;
    private final AlertRuleService alertRuleService;
    private final AlertNotifyService alertNotifyService;
    private final AlertSilenceService alertSilenceService;
    private final UserMapper userMapper;

    @GetMapping
    @PreAuthorize("hasAuthority('monitor:view')")
    public R<PageResult<AlertRecord>> page(@RequestParam(defaultValue = "1") long page,
                                           @RequestParam(defaultValue = "20") long pageSize,
                                           @RequestParam(required = false) String status,
                                           @RequestParam(required = false) String level,
                                           @RequestParam(required = false) String jobId) {
        PageResult<AlertRecord> result = alertService.page(page, Math.min(pageSize, 200), status, level, jobId);
        fillClaimerNames(result.getList());
        return R.ok(result);
    }

    @GetMapping("/rules")
    @PreAuthorize("hasAuthority('monitor:view')")
    public R<List<AlertRule>> rules() {
        return R.ok(alertRuleService.rules());
    }

    @PostMapping("/rules")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<AlertRule> createRule(@RequestBody AlertRule rule) {
        return R.ok(alertRuleService.create(rule));
    }

    @PutMapping("/rules/{id}")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<AlertRule> updateRule(@PathVariable String id, @RequestBody AlertRule rule) {
        return R.ok(alertRuleService.update(id, rule));
    }

    @PostMapping("/rules/{id}/toggle")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<AlertRule> toggleRule(@PathVariable String id, @RequestParam boolean enabled) {
        return R.ok(alertRuleService.toggle(id, enabled));
    }

    @DeleteMapping("/rules/{id}")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<Void> deleteRule(@PathVariable String id) {
        alertRuleService.delete(id);
        return R.ok();
    }

    @PostMapping("/rules/{id}/test")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<Map<String, Object>> testRule(@PathVariable String id) {
        return R.ok(alertRuleService.test(id));
    }

    @GetMapping("/silences")
    @PreAuthorize("hasAuthority('monitor:view')")
    public R<List<AlertSilence>> silences() {
        List<AlertSilence> list = alertSilenceService.list();
        fillOwnerNames(list);
        return R.ok(list);
    }

    @PostMapping("/silences")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<AlertSilence> createSilence(@RequestBody AlertSilence silence) {
        AlertSilence created = alertSilenceService.create(silence);
        fillOwnerNames(List.of(created));
        return R.ok(created);
    }

    @PutMapping("/silences/{id}")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<AlertSilence> updateSilence(@PathVariable String id, @RequestBody AlertSilence silence) {
        AlertSilence updated = alertSilenceService.update(id, silence);
        fillOwnerNames(List.of(updated));
        return R.ok(updated);
    }

    @PostMapping("/silences/{id}/toggle")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<AlertSilence> toggleSilence(@PathVariable String id, @RequestParam boolean enabled) {
        return R.ok(alertSilenceService.toggle(id, enabled));
    }

    @DeleteMapping("/silences/{id}")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<Void> deleteSilence(@PathVariable String id) {
        alertSilenceService.delete(id);
        return R.ok();
    }

    @GetMapping("/channels")
    @PreAuthorize("hasAuthority('monitor:view')")
    public R<List<Map<String, Object>>> channels() {
        return R.ok(alertNotifyService.channels());
    }

    @GetMapping("/notify")
    @PreAuthorize("hasAuthority('monitor:view')")
    public R<PageResult<AlertNotifyLog>> notifyPage(@RequestParam(defaultValue = "1") long page,
                                                    @RequestParam(defaultValue = "20") long pageSize,
                                                    @RequestParam(required = false) String status,
                                                    @RequestParam(required = false) String alertId,
                                                    @RequestParam(required = false) String channel) {
        return R.ok(alertNotifyService.page(page, Math.min(pageSize, 200), status, alertId, channel));
    }

    @PostMapping("/notify/{id}/retry")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<AlertNotifyLog> retryNotify(@PathVariable String id) {
        return R.ok(alertNotifyService.retry(id));
    }

    @PostMapping("/{id}/claim")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<AlertRecord> claim(@PathVariable String id) {
        AlertRecord record = alertService.claim(id);
        fillClaimerNames(List.of(record));
        return R.ok(record);
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasAuthority('monitor:manage')")
    public R<AlertRecord> close(@PathVariable String id) {
        AlertRecord record = alertService.close(id);
        fillClaimerNames(List.of(record));
        return R.ok(record);
    }

    /** 列表展示：按 claimerId 填充认领人姓名（无姓名时回退 username / claimerId）。 */
    private void fillClaimerNames(List<AlertRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        Set<String> ids = records.stream().map(AlertRecord::getClaimerId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Map<String, String> names = new LinkedHashMap<>();
        for (SysUser u : userMapper.selectBatchIds(ids)) {
            names.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName()
                    : (StringUtils.hasText(u.getUsername()) ? u.getUsername() : u.getUserId()));
        }
        for (AlertRecord r : records) {
            if (StringUtils.hasText(r.getClaimerId())) {
                r.setClaimerName(names.getOrDefault(r.getClaimerId(), r.getClaimerId()));
            }
        }
    }

    /** 列表展示：按 ownerId 填充静默窗口创建人姓名（无姓名时回退 username / ownerId）。 */
    private void fillOwnerNames(List<AlertSilence> silences) {
        if (silences == null || silences.isEmpty()) {
            return;
        }
        Set<String> ids = silences.stream().map(AlertSilence::getOwnerId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Map<String, String> names = new LinkedHashMap<>();
        for (SysUser u : userMapper.selectBatchIds(ids)) {
            names.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName()
                    : (StringUtils.hasText(u.getUsername()) ? u.getUsername() : u.getUserId()));
        }
        for (AlertSilence s : silences) {
            if (StringUtils.hasText(s.getOwnerId())) {
                s.setOwnerName(names.getOrDefault(s.getOwnerId(), s.getOwnerId()));
            }
        }
    }
}
