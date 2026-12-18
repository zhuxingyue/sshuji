package com.company.sdp.module.monitor.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.monitor.application.ObservabilityService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 迭代二（M2 可观测）：运行看板与执行链路追踪（monitor:view）。
 */
@RestController
@RequestMapping("/api/v1/monitor")
@RequiredArgsConstructor
public class MonitorController {

    private final ObservabilityService observabilityService;

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('monitor:view')")
    public R<Map<String, Object>> overview() {
        return R.ok(observabilityService.overview());
    }

    @GetMapping("/traces")
    @PreAuthorize("hasAuthority('monitor:view')")
    public R<PageResult<Map<String, Object>>> traces(@RequestParam(defaultValue = "1") long page,
                                                     @RequestParam(defaultValue = "20") long pageSize,
                                                     @RequestParam(required = false) String jobId,
                                                     @RequestParam(required = false) String demandId,
                                                     @RequestParam(required = false) String status,
                                                     @RequestParam(required = false) String traceId) {
        return R.ok(observabilityService.traces(page, Math.min(pageSize, 200), jobId, demandId, status, traceId));
    }

    @GetMapping("/traces/{traceId}")
    @PreAuthorize("hasAuthority('monitor:view')")
    public R<Map<String, Object>> trace(@PathVariable String traceId) {
        return R.ok(observabilityService.trace(traceId));
    }
}
