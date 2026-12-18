package com.company.sdp.module.governance.controller;

import com.company.sdp.common.R;
import com.company.sdp.module.governance.application.GovernanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 迭代二：元数据检索与字段级血缘（lineage:view / lineage:manage）。
 */
@RestController
@RequestMapping("/api/v1/governance")
@RequiredArgsConstructor
public class GovernanceController {

    private final GovernanceService governanceService;

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('lineage:view')")
    public R<Map<String, Object>> overview() {
        return R.ok(governanceService.overview());
    }

    @GetMapping("/metadata")
    @PreAuthorize("hasAuthority('lineage:view')")
    public R<List<Map<String, Object>>> metadata(@RequestParam(required = false) String keyword,
                                                 @RequestParam(required = false) String type,
                                                 @RequestParam(required = false) String demandId,
                                                 @RequestParam(defaultValue = "100") int limit) {
        return R.ok(governanceService.metadata(keyword, type, demandId, limit));
    }

    @GetMapping("/lineage")
    @PreAuthorize("hasAuthority('lineage:view')")
    public R<Map<String, Object>> lineage(@RequestParam(required = false) String demandId,
                                          @RequestParam(required = false) String assetId,
                                          @RequestParam(required = false) String field) {
        return R.ok(governanceService.lineage(demandId, assetId, field));
    }

    @GetMapping("/lineage/impact")
    @PreAuthorize("hasAuthority('lineage:view')")
    public R<Map<String, Object>> impact(@RequestParam String assetId,
                                         @RequestParam(required = false) String field,
                                         @RequestParam(defaultValue = "both") String direction) {
        return R.ok(governanceService.impact(assetId, field, direction));
    }

    @PostMapping("/lineage/sync")
    @PreAuthorize("hasAuthority('lineage:manage')")
    public R<Map<String, Object>> sync(@RequestParam(required = false) String demandId) {
        return R.ok(governanceService.sync(demandId));
    }
}
