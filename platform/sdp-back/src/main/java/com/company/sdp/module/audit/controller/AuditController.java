package com.company.sdp.module.audit.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.audit.entity.AuditLog;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/audits")
@RequiredArgsConstructor
public class AuditController {

    private final AuditService auditService;

    @GetMapping
    @PreAuthorize("hasAuthority('audit:view')")
    public R<PageResult<AuditLog>> page(@RequestParam(defaultValue = "1") long page,
                                        @RequestParam(defaultValue = "20") long pageSize,
                                        @RequestParam(required = false) String module,
                                        @RequestParam(required = false) String bizId,
                                        @RequestParam(required = false) String keyword) {
        return R.ok(auditService.page(page, Math.min(pageSize, 200), module, bizId, keyword));
    }
}
