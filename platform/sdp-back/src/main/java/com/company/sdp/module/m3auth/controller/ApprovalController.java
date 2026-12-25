package com.company.sdp.module.m3auth.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.R;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m1demand.application.DemandAppService;
import com.company.sdp.module.m1demand.domain.DemandStateMachine;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import com.company.sdp.module.m3auth.application.AuthAppService;
import com.company.sdp.module.m3auth.entity.ApprovalFlow;
import com.company.sdp.module.m3auth.entity.ApprovalRecord;
import com.company.sdp.module.m3auth.mapper.ApprovalFlowMapper;
import com.company.sdp.module.m4script.application.ScriptService;
import com.company.sdp.security.SecurityUtils;
import com.company.sdp.security.UserPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FR-11 审批中心：需求生效 / 数据导出 / 脚本准入统一入口。
 * 迭代三：脚本准入（SCRIPT，来源 custom_script.status=待审批）与字段映射准入（MAPPING，来源 agent_mapping_draft）接入待办与决策。
 */
@RestController
@RequestMapping("/api/v1/approvals")
public class ApprovalController {

    private final AuthAppService authAppService;
    private final DemandAppService demandAppService;
    private final DemandMapper demandMapper;
    private final ApprovalFlowMapper approvalFlowMapper;
    private final AuditService auditService;
    private final JdbcTemplate bizJdbc;
    private final ObjectMapper objectMapper;
    private final ScriptService scriptService;

    public ApprovalController(AuthAppService authAppService, DemandAppService demandAppService,
                              DemandMapper demandMapper, ApprovalFlowMapper approvalFlowMapper,
                              AuditService auditService, @Qualifier("bizJdbcTemplate") JdbcTemplate bizJdbc,
                              ObjectMapper objectMapper, ScriptService scriptService) {
        this.authAppService = authAppService;
        this.demandAppService = demandAppService;
        this.demandMapper = demandMapper;
        this.approvalFlowMapper = approvalFlowMapper;
        this.auditService = auditService;
        this.bizJdbc = bizJdbc;
        this.objectMapper = objectMapper;
        this.scriptService = scriptService;
    }

    @GetMapping("/pending")
    @PreAuthorize("hasAuthority('approval:view')")
    public R<List<?>> pending(@RequestParam(defaultValue = "DEMAND") String bizType) {
        if ("DEMAND".equals(bizType)) {
            List<?> list = demandMapper.selectList(new LambdaQueryWrapper<CollectDemand>()
                    .eq(CollectDemand::getStatus, DemandStateMachine.PENDING)
                    .orderByDesc(CollectDemand::getUpdateTime)
                    .last("limit 100"));
            return R.ok(list);
        }
        if ("SCRIPT".equals(bizType)) {
            return R.ok(pendingScripts());
        }
        if ("MAPPING".equals(bizType)) {
            return R.ok(pendingMappingDrafts());
        }
        throw BizException.badRequest("不支持的审批业务类型：" + bizType + "（可选 DEMAND/SCRIPT/MAPPING）");
    }

    /** 脚本待办：携带内容/配置/检查摘要与最新检查 findings（按内容哈希判定检查是否新鲜），供审核人审阅。 */
    private List<Map<String, Object>> pendingScripts() {
        List<Map<String, Object>> rows = bizJdbc.queryForList("SELECT s.script_id AS scriptId, s.demand_id AS demandId, "
                + "d.demand_name AS demandName, s.name AS name, s.description AS description, s.language AS language, "
                + "s.source_type AS sourceType, s.version AS version, s.status AS status, s.content AS content, "
                + "s.content_hash AS contentHash, s.dependency_manifest AS dependencyManifestJson, "
                + "s.network_whitelist AS networkWhitelistJson, s.params AS paramsJson, s.timeout_ms AS timeoutMs, "
                + "s.last_check_status AS lastCheckStatus, s.last_check_hash AS lastCheckHash, "
                + "s.last_check_time AS lastCheckTime, s.last_check_summary AS lastCheckSummary, "
                + "s.owner_id AS ownerId, u.real_name AS ownerName, s.create_time AS createTime, "
                + "s.update_time AS updateTime FROM custom_script s "
                + "LEFT JOIN collect_demand d ON d.demand_id = s.demand_id "
                + "LEFT JOIN sys_user u ON u.user_id = s.owner_id "
                + "WHERE s.status = '待审批' ORDER BY s.update_time DESC LIMIT 100");
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>(row);
            Object contentHash = item.get("contentHash");
            Object checkHash = item.remove("lastCheckHash");
            boolean checkFresh = contentHash != null && checkHash != null
                    && String.valueOf(checkHash).equals(String.valueOf(contentHash));
            item.put("checkFresh", checkFresh);
            item.put("dependencyManifest", parseJsonListItem(item.remove("dependencyManifestJson"), List.of()));
            item.put("networkWhitelist", parseJsonListItem(item.remove("networkWhitelistJson"), List.of()));
            item.put("params", parseJsonMapItem(item.remove("paramsJson"), Map.of()));
            Object scriptId = item.get("scriptId");
            item.put("latestCheck", scriptId == null ? null
                    : scriptService.checkReportForContent(String.valueOf(scriptId),
                    contentHash == null ? null : String.valueOf(contentHash)));
            out.add(item);
        }
        return out;
    }

    private Object parseJsonListItem(Object raw, Object fallback) {
        if (raw instanceof String text && text.trim().startsWith("[")) {
            try {
                return objectMapper.readValue(text, List.class);
            } catch (Exception ignored) {
                return fallback;
            }
        }
        return raw == null ? fallback : raw;
    }

    private Object parseJsonMapItem(Object raw, Object fallback) {
        if (raw instanceof String text && text.trim().startsWith("{")) {
            try {
                return objectMapper.readValue(text, Map.class);
            } catch (Exception ignored) {
                return fallback;
            }
        }
        return raw == null ? fallback : raw;
    }

    private List<Map<String, Object>> pendingMappingDrafts() {
        List<Map<String, Object>> rows = bizJdbc.queryForList("SELECT m.draft_id AS draftId, m.demand_id AS demandId, "
                + "d.demand_name AS demandName, m.trace_id AS traceId, m.issue_count AS issueCount, "
                + "m.items_json AS itemsJson, m.status AS status, m.submit_time AS submitTime, "
                + "m.update_time AS updateTime "
                + "FROM agent_mapping_draft m LEFT JOIN collect_demand d ON d.demand_id = m.demand_id "
                + "WHERE m.status = '待审批' ORDER BY m.submit_time DESC LIMIT 100");
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>(row);
            Object raw = item.remove("itemsJson");
            Object items = raw;
            if (raw instanceof String text && text.trim().startsWith("[")) {
                try {
                    items = objectMapper.readValue(text, List.class);
                } catch (Exception ignored) {
                    items = List.of();
                }
            }
            item.put("items", items == null ? List.of() : items);
            item.put("itemCount", items instanceof List<?> l ? l.size() : 0);
            out.add(item);
        }
        return out;
    }

    @GetMapping("/flows")
    @PreAuthorize("hasAuthority('approval:view')")
    public R<List<ApprovalFlow>> flows() {
        return R.ok(approvalFlowMapper.selectList(new LambdaQueryWrapper<ApprovalFlow>()
                .orderByAsc(ApprovalFlow::getBizType)));
    }

    @GetMapping("/records")
    @PreAuthorize("hasAuthority('approval:view')")
    public R<List<ApprovalRecord>> records(@RequestParam(defaultValue = "DEMAND") String bizType,
                                           @RequestParam(required = false) String bizId) {
        return R.ok(authAppService.records(bizType, bizId));
    }

    @PostMapping("/{bizType}/{bizId}")
    @PreAuthorize("hasAnyAuthority('approval:audit','demand:audit')")
    public R<Map<String, Object>> decide(@PathVariable String bizType, @PathVariable String bizId,
                                         @jakarta.validation.Valid @RequestBody DecisionDTO dto) {
        if ("DEMAND".equals(bizType)) {
            if (!"通过".equals(dto.getAction()) && !"驳回".equals(dto.getAction())) {
                throw BizException.badRequest("审批动作仅支持 通过/驳回");
            }
            if ("通过".equals(dto.getAction())) {
                demandAppService.approve(bizId, dto.getOpinion(), dto.isHighRiskConfirm());
            } else {
                demandAppService.reject(bizId, dto.getOpinion());
            }
        } else if ("SCRIPT".equals(bizType)) {
            decideScript(bizId, dto);
        } else if ("MAPPING".equals(bizType)) {
            decideMapping(bizId, dto);
        } else {
            if (!"通过".equals(dto.getAction()) && !"驳回".equals(dto.getAction())) {
                throw BizException.badRequest("审批动作仅支持 通过/驳回");
            }
            authAppService.record(bizType, bizId, dto.getAction(), dto.getOpinion(), dto.isHighRiskConfirm());
            auditService.record("approval", "decide", bizId, bizType + " 审批" + dto.getAction());
        }
        return R.ok(Map.of("bizType", bizType, "bizId", bizId, "action", dto.getAction()));
    }

    /** 脚本准入审批：通过→需检查通过且哈希一致→已生效（落 approved_* 与版本快照），驳回→退回草稿；决策记录落 approval_record。 */
    private void decideScript(String scriptId, DecisionDTO dto) {
        if (!"通过".equals(dto.getAction()) && !"驳回".equals(dto.getAction())) {
            throw BizException.badRequest("审批动作仅支持 通过/驳回");
        }
        scriptService.assertPending(scriptId);
        String next;
        if ("通过".equals(dto.getAction())) {
            scriptService.approve(scriptId);
            next = "已生效";
        } else {
            scriptService.reject(scriptId);
            next = "草稿";
        }
        authAppService.record("SCRIPT", scriptId, dto.getAction(), dto.getOpinion(), dto.isHighRiskConfirm());
        auditService.record("approval", "script.decide", scriptId, "SCRIPT 审批" + dto.getAction() + " → " + next);
    }

    /** 字段映射准入审批：通过→已通过，驳回→已驳回；决策记录落 approval_record（biz_type=MAPPING）。 */
    private void decideMapping(String draftId, DecisionDTO dto) {
        if (!"通过".equals(dto.getAction()) && !"驳回".equals(dto.getAction())) {
            throw BizException.badRequest("审批动作仅支持 通过/驳回");
        }
        List<Map<String, Object>> rows = bizJdbc.queryForList(
                "SELECT status FROM agent_mapping_draft WHERE draft_id = ? LIMIT 1", draftId);
        if (rows.isEmpty()) {
            throw BizException.notFound("映射草稿不存在：" + draftId);
        }
        String status = String.valueOf(rows.get(0).get("status"));
        if (!"待审批".equals(status)) {
            throw BizException.conflict("映射草稿当前状态不是待审批：" + status);
        }
        authAppService.record("MAPPING", draftId, dto.getAction(), dto.getOpinion(), dto.isHighRiskConfirm());
        UserPrincipal approver = SecurityUtils.current();
        String next = "通过".equals(dto.getAction()) ? "已通过" : "已驳回";
        bizJdbc.update("UPDATE agent_mapping_draft SET status = ?, approver_id = ?, approver_name = ?, "
                        + "approve_time = NOW(3), opinion = ?, update_time = NOW(3) "
                        + "WHERE draft_id = ? AND status = '待审批'",
                next, approver.getUserId(), approver.getRealName(), dto.getOpinion(), draftId);
        auditService.record("approval", "mapping.decide", draftId, "MAPPING 审批" + dto.getAction() + " → " + next);
    }

    @Data
    public static class DecisionDTO {
        @NotBlank
        private String action;
        private String opinion;
        private boolean highRiskConfirm = false;
    }
}
