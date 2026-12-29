package com.company.sdp.module.m2credential.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.m2credential.application.AuthTypeSchema;
import com.company.sdp.module.m2credential.application.CredentialService;
import com.company.sdp.module.m2credential.dto.CredentialDTO;
import com.company.sdp.module.m2credential.dto.CredentialView;
import jakarta.validation.Valid;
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

import java.util.List;
import java.util.Map;

/**
 * 迭代五 M4.5：出站凭证中心（/api/v1/credentials）。
 * 响应仅含摘要与掩码配置；明文不进接口、日志与审计。
 */
@RestController
@RequestMapping("/api/v1/credentials")
@RequiredArgsConstructor
public class CredentialController {

    private final CredentialService credentialService;

    @GetMapping
    @PreAuthorize("hasAuthority('credential:view')")
    public R<PageResult<CredentialView>> page(@RequestParam(defaultValue = "1") long page,
                                              @RequestParam(defaultValue = "20") long pageSize,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(required = false) String authType,
                                              @RequestParam(required = false) String status) {
        return R.ok(credentialService.page(page, Math.min(pageSize, 200), keyword, authType, status));
    }

    @GetMapping("/types")
    @PreAuthorize("hasAuthority('credential:view')")
    public R<List<AuthTypeSchema.AuthTypeDef>> types() {
        return R.ok(credentialService.types());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('credential:view')")
    public R<CredentialView> get(@PathVariable String id) {
        return R.ok(credentialService.get(id));
    }

    @GetMapping("/{id}/usages")
    @PreAuthorize("hasAuthority('credential:view')")
    public R<List<Map<String, Object>>> usages(@PathVariable String id) {
        return R.ok(credentialService.usages(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('credential:manage')")
    public R<CredentialView> create(@Valid @RequestBody CredentialDTO dto) {
        return R.ok(credentialService.create(dto));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('credential:manage')")
    public R<CredentialView> update(@PathVariable String id, @Valid @RequestBody CredentialDTO dto) {
        return R.ok(credentialService.update(id, dto));
    }

    @PostMapping("/{id}/rotate")
    @PreAuthorize("hasAuthority('credential:manage')")
    public R<CredentialView> rotate(@PathVariable String id, @Valid @RequestBody CredentialDTO dto) {
        return R.ok(credentialService.rotate(id, dto));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('credential:manage')")
    public R<Void> delete(@PathVariable String id) {
        credentialService.delete(id);
        return R.ok();
    }
}
