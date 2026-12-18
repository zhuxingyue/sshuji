package com.company.sdp.module.openapi.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.m1demand.application.DemandAppService;
import com.company.sdp.module.m8schedule.application.JobAppService;
import com.company.sdp.module.quality.application.QualityService;
import com.company.sdp.module.quality.entity.QualityRule;
import com.company.sdp.module.result.application.ResultAppService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 迭代二（FR-06）开放 API 只读端点：由 OpenApiAuthFilter 完成 API Key + HMAC 验签、限流与幂等，
 * 控制器不对内网 JWT 用户开放（/open-api/** 在 SecurityConfig 中放行，仅由签名网关守卫）。
 */
@RestController
@RequestMapping("/open-api/v1")
@RequiredArgsConstructor
public class OpenApiController {

    private final DemandAppService demandAppService;
    private final ResultAppService resultAppService;
    private final QualityService qualityService;
    private final JobAppService jobAppService;

    @GetMapping("/demands")
    public R<PageResult<com.company.sdp.module.m1demand.entity.CollectDemand>> demands(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword) {
        return R.ok(demandAppService.page(page, Math.min(pageSize, 200), status, keyword, false));
    }

    @GetMapping("/demands/{demandId}")
    public R<Map<String, Object>> demand(@PathVariable String demandId) {
        Map<String, Object> detail = demandAppService.detail(demandId);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("demand", detail.get("demand"));
        vo.put("fieldList", detail.get("fieldList"));
        vo.put("mappings", detail.get("mappings"));
        vo.put("resultTables", detail.get("resultTables"));
        return R.ok(vo);
    }

    @GetMapping("/results")
    public R<PageResult<Map<String, Object>>> results(
            @RequestParam String demandId,
            @RequestParam(required = false) String tableKey,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime start,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime end,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime lastTime,
            @RequestParam(required = false) Long lastId,
            @RequestParam(defaultValue = "20") int pageSize) {
        return R.ok(resultAppService.page(demandId, tableKey, start, end, lastTime, lastId,
                Math.min(pageSize, 200)));
    }

    @GetMapping("/quality/latest")
    public R<List<Map<String, Object>>> latestQuality(@RequestParam String demandId) {
        return R.ok(resultAppService.quality(demandId));
    }

    @GetMapping("/quality/rules")
    public R<List<QualityRule>> qualityRules(@RequestParam(required = false) String demandId) {
        return R.ok(qualityService.rules(demandId));
    }

    @GetMapping("/jobs/{jobId}")
    public R<Map<String, Object>> job(@PathVariable String jobId) {
        return R.ok(jobAppService.detail(jobId));
    }

    @GetMapping("/jobs/{jobId}/logs")
    public R<PageResult<Map<String, Object>>> jobLogs(
            @PathVariable String jobId,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(jobAppService.logs(jobId, page, Math.min(pageSize, 200)));
    }
}
