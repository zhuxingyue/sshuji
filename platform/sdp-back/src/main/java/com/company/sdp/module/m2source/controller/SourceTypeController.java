package com.company.sdp.module.m2source.controller;

import com.company.sdp.common.R;
import com.company.sdp.integration.datasource.SourceTypeRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 迭代五 M4.5：数据源类型注册表（/api/v1/source-types）。
 * 输出各类型的 connectionSchema / credentialSchema / bindingSchema / variables / capabilities，
 * 驱动前端表单、后端校验与 AI schema。
 */
@RestController
@RequestMapping("/api/v1/source-types")
@RequiredArgsConstructor
public class SourceTypeController {

    private final SourceTypeRegistry sourceTypeRegistry;

    @GetMapping
    @PreAuthorize("hasAuthority('source:view')")
    public R<List<Map<String, Object>>> list() {
        return R.ok(sourceTypeRegistry.all().stream().map(sourceTypeRegistry::toView).toList());
    }

    @GetMapping("/{type}")
    @PreAuthorize("hasAuthority('source:view')")
    public R<Map<String, Object>> get(@PathVariable String type) {
        return R.ok(sourceTypeRegistry.toView(sourceTypeRegistry.require(type)));
    }
}
