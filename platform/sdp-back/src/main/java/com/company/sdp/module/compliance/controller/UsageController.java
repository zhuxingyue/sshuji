package com.company.sdp.module.compliance.controller;

import com.company.sdp.common.R;
import com.company.sdp.module.compliance.application.UsagePolicyService;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FR-08 用途与共享限制、数据出境管控：合规视角查看需求用途声明，维护数据出境安全评估结论。
 */
@RestController
@RequestMapping("/api/v1/compliance/usage")
@RequiredArgsConstructor
public class UsageController {

    private final UsagePolicyService usagePolicyService;

    /** 需求用途 / 共享范围 / 出境评估清单。 */
    @GetMapping
    @PreAuthorize("hasAuthority('compliance:view')")
    public R<List<Map<String, Object>>> list(@RequestParam(required = false) String keyword) {
        return R.ok(usagePolicyService.list(keyword));
    }

    /** 可选枚举：用途 / 共享范围 / 出境评估状态（导出登记与需求登记共用）。 */
    @GetMapping("/options")
    @PreAuthorize("hasAnyAuthority('result:export','compliance:view','demand:create','demand:edit')")
    public R<Map<String, Object>> options() {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("purposes", UsagePolicyService.PURPOSES);
        vo.put("shareScopes", UsagePolicyService.SHARE_SCOPES);
        vo.put("crossBorderStatuses", UsagePolicyService.CROSS_BORDER_STATUSES);
        return R.ok(vo);
    }

    /** 维护数据出境安全评估结论（仅合规角色）。 */
    @PutMapping("/{demandId}/cross-border")
    @PreAuthorize("hasAuthority('compliance:manage')")
    public R<CollectDemand> updateCrossBorder(@PathVariable String demandId, @RequestBody CrossBorderDTO dto) {
        return R.ok(usagePolicyService.updateCrossBorder(demandId, dto.getStatus(), dto.getNote()));
    }

    @Data
    public static class CrossBorderDTO {
        @NotBlank(message = "评估状态不能为空")
        private String status;
        /** 评估结论与依据（选填） */
        private String note;
    }
}
