package com.company.sdp.module.monitor.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.monitor.entity.AlertRule;
import com.company.sdp.module.monitor.mapper.AlertRuleMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 迭代二（FR-10）：告警规则管理（CRUD / 启停 / 渠道测试）与告警收敛配置。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AlertRuleService {

    private static final Set<String> LEVELS = Set.of("P1", "P2", "P3", "P4");
    private static final Set<String> STATUSES = Set.of("启用", "停用");

    private final AlertRuleMapper ruleMapper;
    private final AlertNotifyService notifyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public List<AlertRule> rules() {
        return ruleMapper.selectList(new LambdaQueryWrapper<AlertRule>().orderByAsc(AlertRule::getLevel));
    }

    public AlertRule create(AlertRule rule) {
        rule.setRuleId(Ids.id("ar"));
        rule.setCreateTime(LocalDateTime.now());
        normalize(rule, true);
        ruleMapper.insert(rule);
        auditService.record("alert", "rule_create", rule.getRuleId(),
                "新增告警规则：" + rule.getRuleName() + "（" + rule.getLevel() + "，渠道 " + rule.getNotifyChannel() + "）");
        return rule;
    }

    public AlertRule update(String ruleId, AlertRule patch) {
        AlertRule existing = require(ruleId);
        if (patch.getRuleName() != null) {
            existing.setRuleName(patch.getRuleName());
        }
        if (patch.getMetric() != null) {
            existing.setMetric(patch.getMetric());
        }
        if (patch.getThreshold() != null) {
            existing.setThreshold(patch.getThreshold());
        }
        if (patch.getLevel() != null) {
            existing.setLevel(patch.getLevel());
        }
        if (patch.getNotifyChannel() != null) {
            existing.setNotifyChannel(patch.getNotifyChannel());
        }
        if (patch.getRepeatInterval() != null) {
            existing.setRepeatInterval(patch.getRepeatInterval());
        }
        if (patch.getStatus() != null) {
            existing.setStatus(patch.getStatus());
        }
        normalize(existing, false);
        ruleMapper.update(null, new LambdaUpdateWrapper<AlertRule>()
                .eq(AlertRule::getRuleId, ruleId)
                .set(AlertRule::getRuleName, existing.getRuleName())
                .set(AlertRule::getMetric, existing.getMetric())
                .set(AlertRule::getThreshold, existing.getThreshold())
                .set(AlertRule::getLevel, existing.getLevel())
                .set(AlertRule::getNotifyChannel, existing.getNotifyChannel())
                .set(AlertRule::getRepeatInterval, existing.getRepeatInterval())
                .set(AlertRule::getStatus, existing.getStatus()));
        auditService.record("alert", "rule_update", ruleId, "更新告警规则：" + existing.getRuleName());
        return existing;
    }

    public AlertRule toggle(String ruleId, boolean enabled) {
        AlertRule existing = require(ruleId);
        existing.setStatus(enabled ? "启用" : "停用");
        ruleMapper.updateById(existing);
        auditService.record("alert", "rule_toggle", ruleId, (enabled ? "启用" : "停用") + "告警规则");
        return existing;
    }

    public void delete(String ruleId) {
        require(ruleId);
        ruleMapper.deleteById(ruleId);
        auditService.record("alert", "rule_delete", ruleId, "删除告警规则");
    }

    /** 规则渠道连通性测试：按规则配置渠道逐个测试。 */
    public Map<String, Object> test(String ruleId) {
        AlertRule rule = require(ruleId);
        List<String> channels = notifyService.parseChannels(rule.getNotifyChannel());
        List<Map<String, Object>> results = new ArrayList<>();
        boolean allOk = true;
        for (String channel : channels) {
            Map<String, Object> r = notifyService.test(channel);
            results.add(r);
            if (!Boolean.TRUE.equals(r.get("ok"))) {
                allOk = false;
            }
        }
        auditService.record("alert", "rule_test", ruleId, "测试告警规则渠道：" + channels);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("ruleId", ruleId);
        vo.put("ok", allOk);
        vo.put("results", results);
        return vo;
    }

    private AlertRule require(String ruleId) {
        AlertRule rule = ruleMapper.selectById(ruleId);
        if (rule == null) {
            throw BizException.notFound("告警规则不存在：" + ruleId);
        }
        return rule;
    }

    private void normalize(AlertRule rule, boolean creating) {
        if (creating || rule.getRuleName() != null) {
            if (!StringUtils.hasText(rule.getRuleName())) {
                throw BizException.badRequest("规则名称不能为空");
            }
        }
        if (creating || rule.getMetric() != null) {
            if (!StringUtils.hasText(rule.getMetric())) {
                throw BizException.badRequest("监控指标不能为空");
            }
        }
        if (!StringUtils.hasText(rule.getLevel())) {
            rule.setLevel("P2");
        }
        if (!LEVELS.contains(rule.getLevel())) {
            throw BizException.badRequest("告警级别非法，可选值：" + LEVELS);
        }
        Set<String> valid = new LinkedHashSet<>();
        if (StringUtils.hasText(rule.getNotifyChannel())) {
            List<String> raw = new ArrayList<>();
            String text = rule.getNotifyChannel().trim();
            if (text.startsWith("[")) {
                try {
                    raw = objectMapper.readValue(text, new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
                    });
                } catch (Exception e) {
                    throw BizException.badRequest("通知渠道必须是 JSON 数组");
                }
            } else {
                for (String c : text.split("[,;]")) {
                    raw.add(c);
                }
            }
            for (String c : raw) {
                if (!StringUtils.hasText(c)) {
                    continue;
                }
                String up = c.trim().toUpperCase();
                if (!AlertNotifyService.CHANNELS.contains(up)) {
                    throw BizException.badRequest("通知渠道非法：" + c + "，可选值：" + AlertNotifyService.CHANNELS);
                }
                valid.add(up);
            }
        }
        if (valid.isEmpty()) {
            valid.add("LOG");
        }
        try {
            rule.setNotifyChannel(objectMapper.writeValueAsString(new ArrayList<>(valid)));
        } catch (Exception e) {
            throw BizException.badRequest("通知渠道序列化失败");
        }
        if (StringUtils.hasText(rule.getThreshold())) {
            try {
                objectMapper.readTree(rule.getThreshold());
            } catch (Exception e) {
                throw BizException.badRequest("阈值必须是合法 JSON");
            }
        } else if (creating) {
            rule.setThreshold("{}");
        }
        if (rule.getRepeatInterval() == null) {
            rule.setRepeatInterval(600);
        }
        if (rule.getRepeatInterval() < 0) {
            throw BizException.badRequest("重复间隔不能为负数");
        }
        if (!StringUtils.hasText(rule.getStatus())) {
            rule.setStatus("启用");
        }
        if (!STATUSES.contains(rule.getStatus())) {
            throw BizException.badRequest("状态非法，可选值：" + STATUSES);
        }
    }
}
