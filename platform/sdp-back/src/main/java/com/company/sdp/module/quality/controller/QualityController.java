package com.company.sdp.module.quality.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.quality.application.QualityService;
import com.company.sdp.module.quality.entity.QualityRule;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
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

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * FR-09 质量治理（迭代二）：看板、批次列表、规则维护、批次复算与隔离。
 */
@RestController
@RequestMapping("/api/v1/quality")
@RequiredArgsConstructor
public class QualityController {

    private final QualityService qualityService;

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('quality:view')")
    public R<Map<String, Object>> overview(@RequestParam(defaultValue = "7") int days) {
        return R.ok(qualityService.overview(days));
    }

    @GetMapping("/batches")
    @PreAuthorize("hasAuthority('quality:view')")
    public R<PageResult<Map<String, Object>>> batches(@RequestParam(defaultValue = "1") long page,
                                                      @RequestParam(defaultValue = "20") long pageSize,
                                                      @RequestParam(required = false) String demandId,
                                                      @RequestParam(required = false) String filter) {
        return R.ok(qualityService.batches(page, Math.min(pageSize, 200), demandId, filter));
    }

    @GetMapping("/batch")
    @PreAuthorize("hasAuthority('quality:view')")
    public R<Map<String, Object>> batch(@RequestParam String demandId, @RequestParam String batchNo) {
        return R.ok(qualityService.batch(demandId, batchNo));
    }

    @GetMapping("/rules")
    @PreAuthorize("hasAuthority('quality:view')")
    public R<List<QualityRule>> rules(@RequestParam(required = false) String demandId) {
        return R.ok(qualityService.rules(demandId));
    }

    @PostMapping("/rules")
    @PreAuthorize("hasAuthority('quality:manage')")
    public R<QualityRule> createRule(@Valid @RequestBody QualityRuleDTO dto) {
        return R.ok(qualityService.createRule(toRule(dto)));
    }

    @PutMapping("/rules/{id}")
    @PreAuthorize("hasAuthority('quality:manage')")
    public R<QualityRule> updateRule(@PathVariable String id, @RequestBody QualityRuleDTO dto) {
        return R.ok(qualityService.updateRule(id, toRule(dto)));
    }

    @PostMapping("/rules/{id}/toggle")
    @PreAuthorize("hasAuthority('quality:manage')")
    public R<QualityRule> toggleRule(@PathVariable String id, @RequestParam boolean enabled) {
        return R.ok(qualityService.toggleRule(id, enabled));
    }

    @DeleteMapping("/rules/{id}")
    @PreAuthorize("hasAuthority('quality:manage')")
    public R<Void> deleteRule(@PathVariable String id) {
        qualityService.deleteRule(id);
        return R.ok();
    }

    @PostMapping("/batches/recompute")
    @PreAuthorize("hasAuthority('quality:manage')")
    public R<Map<String, Object>> recompute(@Valid @RequestBody BatchDTO dto) {
        return R.ok(qualityService.recompute(dto.getDemandId(), dto.getBatchNo()));
    }

    @PostMapping("/batches/isolate")
    @PreAuthorize("hasAuthority('quality:manage')")
    public R<Map<String, Object>> isolate(@Valid @RequestBody IsolateDTO dto) {
        return R.ok(qualityService.isolate(dto.getDemandId(), dto.getBatchNo(), dto.getAction()));
    }

    /** 兼容旧版只读接口：按需求查看最近质量结果。 */
    @GetMapping("/results")
    @PreAuthorize("hasAuthority('quality:view')")
    public R<List<Map<String, Object>>> results(@RequestParam String demandId) {
        return R.ok(qualityService.batches(1, 20, demandId, null).getList());
    }

    private QualityRule toRule(QualityRuleDTO dto) {
        QualityRule rule = new QualityRule();
        rule.setDemandId(dto.getDemandId());
        rule.setFieldName(dto.getFieldName());
        rule.setRuleType(dto.getRuleType());
        rule.setRuleExpr(dto.getRuleExpr());
        rule.setAction(dto.getAction());
        rule.setWeight(dto.getWeight());
        rule.setStatus(dto.getStatus());
        return rule;
    }

    @Data
    public static class QualityRuleDTO {
        private String demandId;
        private String fieldName;
        @NotBlank(message = "规则类型不能为空")
        private String ruleType;
        private String ruleExpr;
        private String action;
        private BigDecimal weight;
        private String status;
    }

    @Data
    public static class BatchDTO {
        @NotBlank(message = "demandId 不能为空")
        private String demandId;
        @NotBlank(message = "batchNo 不能为空")
        private String batchNo;
    }

    @Data
    public static class IsolateDTO {
        @NotBlank(message = "demandId 不能为空")
        private String demandId;
        @NotBlank(message = "batchNo 不能为空")
        private String batchNo;
        @NotBlank(message = "action 不能为空")
        private String action;
    }
}
