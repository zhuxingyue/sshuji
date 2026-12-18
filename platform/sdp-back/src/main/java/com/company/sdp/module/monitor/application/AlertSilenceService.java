package com.company.sdp.module.monitor.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.monitor.entity.AlertRule;
import com.company.sdp.module.monitor.entity.AlertSilence;
import com.company.sdp.module.monitor.mapper.AlertRuleMapper;
import com.company.sdp.module.monitor.mapper.AlertSilenceMapper;
import com.company.sdp.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 迭代二（FR-10）：告警静默窗口。
 * - 窗口按「规则 / 任务 / 级别」三维收敛，任一维度留空表示不限；
 * - 窗口内命中的告警通知不再外发（通知记录记为「已静默」），告警记录本身照常落库；
 * - 窗口结束后不补发，运维可在通知记录页人工补发（人工补发忽略静默窗口）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AlertSilenceService {

    private static final Set<String> LEVELS = Set.of("P1", "P2", "P3", "P4");
    private static final Set<String> STATUSES = Set.of("启用", "停用");
    private static final long CACHE_MS = 30_000L;

    private final AlertSilenceMapper silenceMapper;
    private final AlertRuleMapper ruleMapper;
    private final AuditService auditService;

    private volatile List<AlertSilence> cache;
    private volatile long cacheAt;

    public List<AlertSilence> list() {
        List<AlertSilence> list = silenceMapper.selectList(new LambdaQueryWrapper<AlertSilence>()
                .orderByDesc(AlertSilence::getStartTime)
                .last("limit 200"));
        LocalDateTime now = LocalDateTime.now();
        Set<String> ruleIds = new LinkedHashSet<>();
        for (AlertSilence s : list) {
            if (StringUtils.hasText(s.getRuleId())) {
                ruleIds.add(s.getRuleId());
            }
        }
        Map<String, String> ruleNames = new LinkedHashMap<>();
        if (!ruleIds.isEmpty()) {
            for (AlertRule r : ruleMapper.selectBatchIds(ruleIds)) {
                ruleNames.put(r.getRuleId(), r.getRuleName());
            }
        }
        for (AlertSilence s : list) {
            s.setRuleName(StringUtils.hasText(s.getRuleId())
                    ? ruleNames.getOrDefault(s.getRuleId(), s.getRuleId()) : null);
            s.setActive("启用".equals(s.getStatus()) && within(s, now));
        }
        return list;
    }

    public AlertSilence create(AlertSilence silence) {
        silence.setSilenceId(Ids.id("sl"));
        silence.setOwnerId(SecurityUtils.userId());
        silence.setCreateTime(LocalDateTime.now());
        silence.setUpdateTime(LocalDateTime.now());
        normalize(silence, true);
        silenceMapper.insert(silence);
        invalidate();
        auditService.record("alert", "silence_create", silence.getSilenceId(),
                "新增静默窗口：" + silence.getName() + "（" + silence.getStartTime() + " ~ " + silence.getEndTime() + "）");
        return silence;
    }

    public AlertSilence update(String silenceId, AlertSilence patch) {
        AlertSilence existing = require(silenceId);
        existing.setName(patch.getName());
        existing.setRuleId(patch.getRuleId());
        existing.setJobId(patch.getJobId());
        existing.setLevel(patch.getLevel());
        existing.setStartTime(patch.getStartTime());
        existing.setEndTime(patch.getEndTime());
        existing.setReason(patch.getReason());
        if (StringUtils.hasText(patch.getStatus())) {
            existing.setStatus(patch.getStatus());
        }
        normalize(existing, false);
        existing.setUpdateTime(LocalDateTime.now());
        silenceMapper.update(null, new LambdaUpdateWrapper<AlertSilence>()
                .eq(AlertSilence::getSilenceId, silenceId)
                .set(AlertSilence::getName, existing.getName())
                .set(AlertSilence::getRuleId, existing.getRuleId())
                .set(AlertSilence::getJobId, existing.getJobId())
                .set(AlertSilence::getLevel, existing.getLevel())
                .set(AlertSilence::getStartTime, existing.getStartTime())
                .set(AlertSilence::getEndTime, existing.getEndTime())
                .set(AlertSilence::getReason, existing.getReason())
                .set(AlertSilence::getStatus, existing.getStatus())
                .set(AlertSilence::getUpdateTime, existing.getUpdateTime()));
        invalidate();
        auditService.record("alert", "silence_update", silenceId, "更新静默窗口：" + existing.getName());
        return existing;
    }

    public AlertSilence toggle(String silenceId, boolean enabled) {
        AlertSilence existing = require(silenceId);
        existing.setStatus(enabled ? "启用" : "停用");
        existing.setUpdateTime(LocalDateTime.now());
        silenceMapper.updateById(existing);
        invalidate();
        auditService.record("alert", "silence_toggle", silenceId, (enabled ? "启用" : "停用") + "静默窗口");
        return existing;
    }

    public void delete(String silenceId) {
        require(silenceId);
        silenceMapper.deleteById(silenceId);
        invalidate();
        auditService.record("alert", "silence_delete", silenceId, "删除静默窗口");
    }

    /**
     * 命中判定：返回第一条命中的启用窗口，未命中返回 null。
     * 通知投递链路高频调用，窗口列表缓存 30s。
     */
    public AlertSilence match(String ruleId, String jobId, String level) {
        LocalDateTime now = LocalDateTime.now();
        for (AlertSilence s : enabledWindows()) {
            if (!within(s, now)) {
                continue;
            }
            if (StringUtils.hasText(s.getRuleId()) && !s.getRuleId().equals(ruleId)) {
                continue;
            }
            if (StringUtils.hasText(s.getJobId()) && !s.getJobId().equals(jobId)) {
                continue;
            }
            if (StringUtils.hasText(s.getLevel()) && !s.getLevel().equals(level)) {
                continue;
            }
            return s;
        }
        return null;
    }

    /** 规则 / 窗口维护后主动失效缓存，避免最长 30s 的生效延迟。 */
    public void invalidate() {
        cache = null;
        cacheAt = 0L;
    }

    private List<AlertSilence> enabledWindows() {
        long now = System.currentTimeMillis();
        if (cache == null || now - cacheAt > CACHE_MS) {
            cache = silenceMapper.selectList(new LambdaQueryWrapper<AlertSilence>()
                    .eq(AlertSilence::getStatus, "启用")
                    .ge(AlertSilence::getEndTime, LocalDateTime.now())
                    .orderByDesc(AlertSilence::getStartTime)
                    .last("limit 200"));
            cacheAt = now;
        }
        return cache;
    }

    private boolean within(AlertSilence s, LocalDateTime now) {
        return s.getStartTime() != null && s.getEndTime() != null
                && !now.isBefore(s.getStartTime()) && !now.isAfter(s.getEndTime());
    }

    private AlertSilence require(String silenceId) {
        AlertSilence s = silenceMapper.selectById(silenceId);
        if (s == null) {
            throw BizException.notFound("静默窗口不存在：" + silenceId);
        }
        return s;
    }

    private void normalize(AlertSilence s, boolean creating) {
        if (creating || s.getName() != null) {
            if (!StringUtils.hasText(s.getName())) {
                throw BizException.badRequest("窗口名称不能为空");
            }
        }
        if (s.getStartTime() == null || s.getEndTime() == null) {
            throw BizException.badRequest("开始时间与结束时间不能为空");
        }
        if (!s.getEndTime().isAfter(s.getStartTime())) {
            throw BizException.badRequest("结束时间必须晚于开始时间");
        }
        if (StringUtils.hasText(s.getLevel()) && !LEVELS.contains(s.getLevel())) {
            throw BizException.badRequest("告警级别非法，可选值：" + LEVELS);
        }
        if (StringUtils.hasText(s.getRuleId()) && ruleMapper.selectById(s.getRuleId()) == null) {
            throw BizException.badRequest("告警规则不存在：" + s.getRuleId());
        }
        if (!StringUtils.hasText(s.getStatus())) {
            s.setStatus("启用");
        }
        if (!STATUSES.contains(s.getStatus())) {
            throw BizException.badRequest("状态非法，可选值：" + STATUSES);
        }
        trimToNull(s);
    }

    private void trimToNull(AlertSilence s) {
        s.setName(s.getName() == null ? null : s.getName().trim());
        s.setRuleId(blankToNull(s.getRuleId()));
        s.setJobId(blankToNull(s.getJobId()));
        s.setLevel(blankToNull(s.getLevel()));
        s.setReason(blankToNull(s.getReason()));
    }

    private String blankToNull(String v) {
        return StringUtils.hasText(v) ? v.trim() : null;
    }
}
