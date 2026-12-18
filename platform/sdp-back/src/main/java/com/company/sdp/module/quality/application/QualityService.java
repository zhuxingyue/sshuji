package com.company.sdp.module.quality.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.common.PageResult;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import com.company.sdp.module.quality.entity.QualityRule;
import com.company.sdp.module.quality.mapper.QualityRuleMapper;
import com.company.sdp.module.result.application.ResultTableService;
import com.company.sdp.module.result.entity.ResultTableMeta;
import com.company.sdp.module.result.infrastructure.ResultRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * FR-09 质量治理（迭代二）：看板统计、质量规则维护、批次质量复算与批次隔离/放行。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QualityService {

    private static final Set<String> RULE_TYPES = Set.of("完整性", "唯一性", "有效性", "一致性", "及时性", "波动性");
    private static final Set<String> ACTIONS = Set.of("告警", "隔离", "阻断");
    private static final Set<String> STATUSES = Set.of("启用", "停用");

    private final QualityRuleMapper ruleMapper;
    private final ResultRepository resultRepository;
    private final ResultTableService resultTableService;
    private final DemandMapper demandMapper;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    @Value("${sdp.worker.quality-threshold:90}")
    private BigDecimal threshold;

    /** 质量治理看板：汇总指标 + 趋势 + 低分需求 + 最近批次。 */
    public Map<String, Object> overview(int days) {
        Map<String, Object> summary = resultRepository.qualitySummary();
        long total = num(summary.get("totalBatches"));
        long passed = num(summary.get("passedBatches"));
        double passRate = total == 0 ? 100.0 : round(passed * 100.0 / total, 2);
        summary.put("passRate", passRate);
        if (threshold != null) {
            summary.put("threshold", threshold);
        }
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("summary", summary);
        vo.put("trend", resultRepository.qualityTrend(days));
        List<Map<String, Object>> failed = resultRepository.failedQualityByDemand(10);
        fillDemandNames(failed);
        vo.put("failedByDemand", failed);
        List<Map<String, Object>> recent = resultRepository.recentQuality(10);
        enrichBatches(recent);
        vo.put("recent", recent);
        vo.put("threshold", threshold);
        return vo;
    }

    public PageResult<Map<String, Object>> batches(long page, long pageSize, String demandId, String filter) {
        PageResult<Map<String, Object>> result = resultRepository.pageQuality(page, pageSize, demandId, filter);
        enrichBatches(result.getList());
        return result;
    }

    public Map<String, Object> batch(String demandId, String batchNo) {
        Map<String, Object> row = resultRepository.qualityBatch(demandId, batchNo);
        if (row == null) {
            throw BizException.notFound("质量批次不存在：" + demandId + " / " + batchNo);
        }
        enrichBatches(new ArrayList<>(List.of(row)));
        return row;
    }

    public List<QualityRule> rules(String demandId) {
        LambdaQueryWrapper<QualityRule> q = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(demandId)) {
            q.and(w -> w.isNull(QualityRule::getDemandId).or().eq(QualityRule::getDemandId, demandId));
        }
        q.orderByAsc(QualityRule::getRuleType).orderByAsc(QualityRule::getRuleId);
        return ruleMapper.selectList(q);
    }

    public QualityRule createRule(QualityRule rule) {
        rule.setRuleId(Ids.id("QR"));
        rule.setDemandId(blankToNull(rule.getDemandId()));
        rule.setFieldName(blankToNull(rule.getFieldName()));
        normalizeRule(rule, true);
        rule.setCreateTime(LocalDateTime.now());
        ruleMapper.insert(rule);
        auditService.record("quality", "rule_create", rule.getRuleId(),
                "新增质量规则：" + rule.getRuleType() + (rule.getDemandId() == null ? "（全局）" : "（需求 " + rule.getDemandId() + "）"));
        return rule;
    }

    public QualityRule updateRule(String ruleId, QualityRule patch) {
        QualityRule existing = requireRule(ruleId);
        if (patch.getDemandId() != null) {
            existing.setDemandId(blankToNull(patch.getDemandId()));
        }
        if (patch.getFieldName() != null) {
            existing.setFieldName(blankToNull(patch.getFieldName()));
        }
        if (patch.getRuleType() != null) {
            existing.setRuleType(patch.getRuleType());
        }
        if (patch.getRuleExpr() != null) {
            existing.setRuleExpr(blankToNull(patch.getRuleExpr()));
        }
        if (patch.getAction() != null) {
            existing.setAction(patch.getAction());
        }
        if (patch.getWeight() != null) {
            existing.setWeight(patch.getWeight());
        }
        if (patch.getStatus() != null) {
            existing.setStatus(patch.getStatus());
        }
        normalizeRule(existing, false);
        ruleMapper.update(null, new LambdaUpdateWrapper<QualityRule>()
                .eq(QualityRule::getRuleId, ruleId)
                .set(QualityRule::getDemandId, existing.getDemandId())
                .set(QualityRule::getFieldName, existing.getFieldName())
                .set(QualityRule::getRuleType, existing.getRuleType())
                .set(QualityRule::getRuleExpr, existing.getRuleExpr())
                .set(QualityRule::getAction, existing.getAction())
                .set(QualityRule::getWeight, existing.getWeight())
                .set(QualityRule::getStatus, existing.getStatus()));
        auditService.record("quality", "rule_update", ruleId, "更新质量规则：" + existing.getRuleType());
        return existing;
    }

    public QualityRule toggleRule(String ruleId, boolean enabled) {
        QualityRule existing = requireRule(ruleId);
        existing.setStatus(enabled ? "启用" : "停用");
        ruleMapper.updateById(existing);
        auditService.record("quality", "rule_toggle", ruleId, (enabled ? "启用" : "停用") + "质量规则");
        return existing;
    }

    public void deleteRule(String ruleId) {
        requireRule(ruleId);
        ruleMapper.deleteById(ruleId);
        auditService.record("quality", "rule_delete", ruleId, "删除质量规则");
    }

    /**
     * 批次质量复算：按需求结果表按 batch_no 重新统计总行数与正常行数，按阈值重算得分。
     * 结果明细（各表统计、阈值、公式、规则权重）落 rule_detail，便于追溯与复算核对。
     */
    public Map<String, Object> recompute(String demandId, String batchNo) {
        if (!StringUtils.hasText(demandId) || !StringUtils.hasText(batchNo)) {
            throw BizException.badRequest("demandId 与 batchNo 不能为空");
        }
        CollectDemand demand = demandMapper.selectById(demandId);
        if (demand == null) {
            throw BizException.notFound("需求不存在：" + demandId);
        }
        List<ResultTableMeta> metas = resultTableService.listByDemand(demandId);
        int total = 0;
        int pass = 0;
        List<Map<String, Object>> tableStats = new ArrayList<>();
        for (ResultTableMeta meta : metas) {
            Map<String, Object> stat = new LinkedHashMap<>();
            stat.put("tableKey", meta.getTableKey() == null ? "" : meta.getTableKey());
            stat.put("tableName", meta.getTableName());
            stat.put("displayName", meta.getDisplayName());
            try {
                Map<String, Object> row = resultRepository.batchRowStats(meta.getTableName(), batchNo);
                int t = num(row.get("total"));
                int p = num(row.get("passCount"));
                stat.put("total", t);
                stat.put("pass", p);
                stat.put("fail", t - p);
                total += t;
                pass += p;
            } catch (Exception e) {
                log.warn("质量复算统计失败 table={} batchNo={}: {}", meta.getTableName(), batchNo, e.getMessage());
                stat.put("error", e.getMessage());
            }
            tableStats.add(stat);
        }
        int fail = total - pass;
        BigDecimal score = total == 0 ? BigDecimal.valueOf(100)
                : BigDecimal.valueOf(pass * 100.0 / total).setScale(2, RoundingMode.HALF_UP);
        BigDecimal limit = threshold == null ? BigDecimal.valueOf(90) : threshold;
        boolean passed = score.compareTo(limit) >= 0;

        Map<String, Object> existing = resultRepository.qualityBatch(demandId, batchNo);
        if (existing == null) {
            throw BizException.notFound("质量批次不存在：" + demandId + " / " + batchNo);
        }
        String jobId = existing.get("jobId") == null ? null : String.valueOf(existing.get("jobId"));

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("formula", "passCount / totalCount * 100");
        detail.put("threshold", limit);
        detail.put("totalCount", total);
        detail.put("passCount", pass);
        detail.put("failCount", fail);
        detail.put("score", score);
        detail.put("batchPassed", passed);
        detail.put("tables", tableStats);
        detail.put("rules", rules(demandId));
        detail.put("recomputedAt", LocalDateTime.now().toString());
        String detailJson;
        try {
            detailJson = objectMapper.writeValueAsString(detail);
        } catch (Exception e) {
            throw new IllegalStateException("质量复算明细序列化失败", e);
        }
        resultRepository.saveRecomputedQuality(demandId, jobId, batchNo, total, pass, fail, score, passed, detailJson);
        auditService.record("quality", "recompute", demandId,
                "批次 " + batchNo + " 复算完成：得分 " + score + "（" + pass + "/" + total + "）");
        return batch(demandId, batchNo);
    }

    /** 批次隔离处置：isolate=已隔离，release=已放行，reset=恢复正常。 */
    public Map<String, Object> isolate(String demandId, String batchNo, String action) {
        if (!StringUtils.hasText(demandId) || !StringUtils.hasText(batchNo) || !StringUtils.hasText(action)) {
            throw BizException.badRequest("demandId、batchNo、action 不能为空");
        }
        String status = switch (action) {
            case "isolate" -> "已隔离";
            case "release" -> "已放行";
            case "reset" -> "正常";
            default -> throw BizException.badRequest("不支持的处置动作：" + action);
        };
        if (resultRepository.updateIsolateStatus(demandId, batchNo, status) == 0) {
            throw BizException.notFound("质量批次不存在：" + demandId + " / " + batchNo);
        }
        auditService.record("quality", "isolate", demandId,
                "批次 " + batchNo + " 隔离状态变更为：" + status);
        return batch(demandId, batchNo);
    }

    private QualityRule requireRule(String ruleId) {
        QualityRule rule = ruleMapper.selectById(ruleId);
        if (rule == null) {
            throw BizException.notFound("质量规则不存在：" + ruleId);
        }
        return rule;
    }

    private void normalizeRule(QualityRule rule, boolean creating) {
        if (creating || rule.getRuleType() != null) {
            if (!StringUtils.hasText(rule.getRuleType()) || !RULE_TYPES.contains(rule.getRuleType())) {
                throw BizException.badRequest("规则类型非法，可选值：" + RULE_TYPES);
            }
        }
        if (!StringUtils.hasText(rule.getAction())) {
            rule.setAction("告警");
        }
        if (!ACTIONS.contains(rule.getAction())) {
            throw BizException.badRequest("处置动作非法，可选值：" + ACTIONS);
        }
        if (rule.getWeight() == null) {
            rule.setWeight(new BigDecimal("0.1000"));
        }
        if (rule.getWeight().compareTo(BigDecimal.ZERO) < 0 || rule.getWeight().compareTo(BigDecimal.ONE) > 0) {
            throw BizException.badRequest("权重需在 0~1 之间");
        }
        if (!StringUtils.hasText(rule.getStatus())) {
            rule.setStatus("启用");
        }
        if (!STATUSES.contains(rule.getStatus())) {
            throw BizException.badRequest("状态非法，可选值：" + STATUSES);
        }
        if (StringUtils.hasText(rule.getRuleExpr())) {
            try {
                objectMapper.readTree(rule.getRuleExpr());
            } catch (Exception e) {
                throw BizException.badRequest("规则表达式必须是合法 JSON");
            }
        } else {
            rule.setRuleExpr(null);
        }
        if (rule.getDemandId() != null && demandMapper.selectById(rule.getDemandId()) == null) {
            throw BizException.badRequest("关联需求不存在：" + rule.getDemandId());
        }
    }

    private void fillDemandNames(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        Set<String> ids = rows.stream().map(r -> str(r.get("demandId")))
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Map<String, String> names = new HashMap<>();
        for (CollectDemand d : demandMapper.selectBatchIds(ids)) {
            names.put(d.getDemandId(), d.getDemandName());
        }
        for (Map<String, Object> row : rows) {
            String id = str(row.get("demandId"));
            row.put("demandName", names.getOrDefault(id, id));
        }
    }

    private void enrichBatches(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        fillDemandNames(rows);
        for (Map<String, Object> row : rows) {
            Object passed = row.get("batchPassed");
            boolean isPassed = passed instanceof Boolean b ? b
                    : (passed instanceof Number n ? n.intValue() == 1 : "1".equals(String.valueOf(passed)));
            row.put("passed", isPassed);
            Object detail = row.get("ruleDetail");
            if (detail instanceof String s && StringUtils.hasText(s)) {
                try {
                    row.put("ruleDetailParsed", objectMapper.readValue(s, new TypeReference<Map<String, Object>>() {
                    }));
                } catch (Exception ignored) {
                    // 历史明细非 JSON 时保留原字段
                }
            }
        }
    }

    private int num(Object v) {
        return v instanceof Number n ? n.intValue() : 0;
    }

    private double round(double v, int scale) {
        return BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP).doubleValue();
    }

    private String blankToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
