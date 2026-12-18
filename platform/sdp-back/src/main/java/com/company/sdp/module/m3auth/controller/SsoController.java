package com.company.sdp.module.m3auth.controller;

import com.company.sdp.common.R;
import com.company.sdp.module.m3auth.application.SsoService;
import com.company.sdp.module.m3auth.entity.SsoProvider;
import jakarta.servlet.http.HttpServletRequest;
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
 * 迭代二（FR-04/SSO）：公开的 SSO 登录入口 + 管理端提供方配置。
 * 公开路径 /api/v1/auth/sso/** 已在 SecurityConfig 放行；管理端 /api/v1/sso/** 需 ROLE_ADMIN。
 */
@RestController
@RequiredArgsConstructor
public class SsoController {

    private final SsoService ssoService;

    // ---------------- 登录页 / 回调（公开） ----------------

    @GetMapping("/api/v1/auth/sso/providers")
    public R<List<Map<String, Object>>> providers() {
        return R.ok(ssoService.publicProviders());
    }

    @PostMapping("/api/v1/auth/sso/{providerId}/authorize")
    public R<Map<String, Object>> authorize(@PathVariable String providerId,
                                            @RequestBody(required = false) Map<String, String> body,
                                            HttpServletRequest request) {
        String redirectUri = body == null ? null : body.get("redirectUri");
        if ((redirectUri == null || redirectUri.isBlank())) {
            String host = request.getHeader("Host");
            if (host != null && !host.isBlank()) {
                redirectUri = request.getScheme() + "://" + host + "/api/v1/auth/sso/" + providerId + "/callback";
            }
        }
        return R.ok(ssoService.authorize(providerId, redirectUri));
    }

    @GetMapping("/api/v1/auth/sso/{providerId}/callback")
    public R<Map<String, Object>> callback(@PathVariable String providerId,
                                           @RequestParam(required = false) String code,
                                           @RequestParam(required = false) String state) {
        return R.ok(ssoService.callback(providerId, code, state));
    }

    @GetMapping("/api/v1/auth/sso/{providerId}/logout-url")
    public R<Map<String, Object>> logoutUrl(@PathVariable String providerId,
                                            @RequestParam(required = false) String redirectUri) {
        return R.ok(ssoService.logoutUrl(providerId, redirectUri));
    }

    // ---------------- 管理端（ROLE_ADMIN） ----------------

    @GetMapping("/api/v1/sso/providers")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public R<List<SsoProvider>> adminList() {
        return R.ok(ssoService.adminList());
    }

    @PostMapping("/api/v1/sso/providers")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public R<SsoProvider> create(@RequestBody SsoProvider input) {
        return R.ok(ssoService.create(input));
    }

    @PutMapping("/api/v1/sso/providers/{id}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public R<SsoProvider> update(@PathVariable String id, @RequestBody SsoProvider patch) {
        return R.ok(ssoService.update(id, patch));
    }

    @PostMapping("/api/v1/sso/providers/{id}/toggle")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public R<SsoProvider> toggle(@PathVariable String id, @RequestParam boolean enabled) {
        return R.ok(ssoService.toggle(id, enabled));
    }

    @DeleteMapping("/api/v1/sso/providers/{id}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public R<Void> delete(@PathVariable String id) {
        ssoService.delete(id);
        return R.ok();
    }
}
