package com.company.sdp.module.compliance.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * FR-08 用途与共享限制、数据出境管控：
 * 需求登记时声明允许用途、共享范围上限与是否涉及数据出境；结果导出必须登记用途与共享范围，
 * 超出需求声明范围或未通过出境安全评估的导出一律拦截（不引入导出审批流）。
 */
@Service
@RequiredArgsConstructor
public class UsagePolicyService {

    /** 允许登记的用途（由低风险到高风险） */
    public static final List<String> PURPOSES = List.of("内部分析", "报表统计", "模型训练", "对外服务", "二次交易");
    /** 共享范围（由窄到宽），导出共享范围不得超过需求声明上限 */
    public static final List<String> SHARE_SCOPES = List.of("仅本人", "部门内", "跨部门", "对外共享");
    public static final List<String> CROSS_BORDER_STATUSES = List.of("未评估", "待评估", "已通过", "未通过");
    public static final String DEFAULT_SHARE_SCOPE = "部门内";
    public static final String CROSS_BORDER_PASSED = "已通过";

    private final DemandMapper demandMapper;
    private final UserMapper userMapper;
    private final AuditService auditService;

    /** 需求登记/编辑：校验并归一化允许用途（去重后逗号拼接；空表示不限制）。 */
    public String normalizeUsageLimit(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        Set<String> codes = new LinkedHashSet<>();
        for (String item : raw) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            String v = item.trim();
            if (!PURPOSES.contains(v)) {
                throw BizException.badRequest("用途不合法：" + v + "（可选 " + String.join("/", PURPOSES) + "）");
            }
            codes.add(v);
        }
        return codes.isEmpty() ? null : String.join(",", codes);
    }

    /** 解析需求允许用途（兼容逗号/分号分隔）。 */
    public List<String> parseUsageLimit(String raw) {
        List<String> list = new ArrayList<>();
        if (!StringUtils.hasText(raw)) {
            return list;
        }
        for (String item : raw.split("[,;、]")) {
            if (StringUtils.hasText(item)) {
                list.add(item.trim());
            }
        }
        return list;
    }

    /** 需求登记/编辑：校验共享范围上限，未填按默认「部门内」。 */
    public String normalizeShareScope(String raw) {
        if (!StringUtils.hasText(raw)) {
            return DEFAULT_SHARE_SCOPE;
        }
        String v = raw.trim();
        if (!SHARE_SCOPES.contains(v)) {
            throw BizException.badRequest("共享范围不合法：" + v + "（可选 " + String.join("/", SHARE_SCOPES) + "）");
        }
        return v;
    }

    /**
     * 导出合规校验：必须登记用途与共享范围；用途需在需求允许范围内、共享范围不得超过需求上限；
     * 声明出境的导出要求需求已声明涉及出境且安全评估已通过。
     */
    public void assertExportAllowed(CollectDemand demand, String purpose, String shareScope, boolean crossBorder) {
        if (!StringUtils.hasText(purpose)) {
            throw BizException.badRequest("导出必须登记用途");
        }
        String p = purpose.trim();
        if (!PURPOSES.contains(p)) {
            throw BizException.badRequest("导出用途不合法：" + p + "（可选 " + String.join("/", PURPOSES) + "）");
        }
        if (!StringUtils.hasText(shareScope)) {
            throw BizException.badRequest("导出必须登记共享范围");
        }
        String scope = shareScope.trim();
        if (!SHARE_SCOPES.contains(scope)) {
            throw BizException.badRequest("共享范围不合法：" + scope + "（可选 " + String.join("/", SHARE_SCOPES) + "）");
        }
        List<String> allowed = parseUsageLimit(demand.getUsageLimit());
        if (!allowed.isEmpty() && !allowed.contains(p)) {
            throw BizException.badRequest("导出用途「" + p + "」超出需求声明的用途范围：" + String.join("、", allowed));
        }
        String limit = StringUtils.hasText(demand.getShareScope())
                ? demand.getShareScope().trim() : DEFAULT_SHARE_SCOPE;
        if (SHARE_SCOPES.indexOf(scope) > SHARE_SCOPES.indexOf(limit)) {
            throw BizException.badRequest("共享范围「" + scope + "」超出需求声明上限「" + limit + "」");
        }
        if (crossBorder) {
            boolean involves = demand.getCrossBorder() != null && demand.getCrossBorder() == 1;
            if (!involves) {
                throw BizException.badRequest("需求未声明涉及数据出境，不得按出境方式导出");
            }
            String status = StringUtils.hasText(demand.getCrossBorderStatus())
                    ? demand.getCrossBorderStatus().trim() : "未评估";
            if (!CROSS_BORDER_PASSED.equals(status)) {
                throw BizException.forbidden("数据出境安全评估未通过（当前：" + status + "），不得外传");
            }
        }
    }

    /** 合规视角：需求用途 / 共享范围 / 出境评估清单。 */
    public List<Map<String, Object>> list(String keyword) {
        List<CollectDemand> demands = demandMapper.selectList(new LambdaQueryWrapper<CollectDemand>()
                .and(StringUtils.hasText(keyword), w -> w
                        .like(CollectDemand::getDemandName, keyword)
                        .or().like(CollectDemand::getDemandId, keyword))
                .orderByDesc(CollectDemand::getCreateTime)
                .last("limit 200"));
        Set<String> ownerIds = demands.stream().map(CollectDemand::getOwnerId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        Map<String, String> names = new LinkedHashMap<>();
        if (!ownerIds.isEmpty()) {
            for (SysUser u : userMapper.selectBatchIds(ownerIds)) {
                names.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername());
            }
        }
        List<Map<String, Object>> out = new ArrayList<>(demands.size());
        for (CollectDemand d : demands) {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("demandId", d.getDemandId());
            vo.put("demandName", d.getDemandName());
            vo.put("status", d.getStatus());
            vo.put("ownerId", d.getOwnerId());
            vo.put("ownerName", names.getOrDefault(d.getOwnerId(), d.getOwnerId()));
            vo.put("authBasis", d.getAuthBasis());
            vo.put("usageLimit", parseUsageLimit(d.getUsageLimit()));
            vo.put("shareScope", StringUtils.hasText(d.getShareScope()) ? d.getShareScope() : DEFAULT_SHARE_SCOPE);
            vo.put("crossBorder", d.getCrossBorder() != null && d.getCrossBorder() == 1);
            vo.put("crossBorderStatus", StringUtils.hasText(d.getCrossBorderStatus())
                    ? d.getCrossBorderStatus() : "未评估");
            vo.put("crossBorderNote", d.getCrossBorderNote());
            vo.put("createTime", d.getCreateTime());
            out.add(vo);
        }
        return out;
    }

    /** 合规维护：更新数据出境安全评估结论（显式 set，支持清空备注）。 */
    public CollectDemand updateCrossBorder(String demandId, String status, String note) {
        CollectDemand demand = demandMapper.selectById(demandId);
        if (demand == null) {
            throw BizException.notFound("需求不存在：" + demandId);
        }
        if (!StringUtils.hasText(status) || !CROSS_BORDER_STATUSES.contains(status.trim())) {
            throw BizException.badRequest("出境评估状态不合法：" + status
                    + "（可选 " + String.join("/", CROSS_BORDER_STATUSES) + "）");
        }
        String value = status.trim();
        String remark = StringUtils.hasText(note) ? truncate(note.trim(), 255) : null;
        demandMapper.update(null, new LambdaUpdateWrapper<CollectDemand>()
                .eq(CollectDemand::getDemandId, demandId)
                .set(CollectDemand::getCrossBorderStatus, value)
                .set(CollectDemand::getCrossBorderNote, remark)
                .set(CollectDemand::getUpdateTime, LocalDateTime.now()));
        demand.setCrossBorderStatus(value);
        demand.setCrossBorderNote(remark);
        auditService.record("compliance", "cross_border_review", demandId,
                "数据出境安全评估：" + value + (remark == null ? "" : "，" + remark));
        return demand;
    }

    private String truncate(String text, int max) {
        return text.length() > max ? text.substring(0, max) : text;
    }
}
