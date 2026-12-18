package com.company.sdp.module.m3auth.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.m3auth.application.SystemAppService;
import com.company.sdp.module.m3auth.dto.UserDTO;
import com.company.sdp.module.m3auth.entity.SysPermission;
import com.company.sdp.module.m3auth.entity.SysRole;
import com.company.sdp.module.m3auth.entity.SysUser;
import jakarta.validation.Valid;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/system")
@RequiredArgsConstructor
public class SystemController {

    private final SystemAppService systemAppService;

    @GetMapping("/users")
    @PreAuthorize("hasAuthority('system:user')")
    public R<PageResult<SysUser>> users(@RequestParam(defaultValue = "1") long page,
                                        @RequestParam(defaultValue = "20") long pageSize,
                                        @RequestParam(required = false) String keyword) {
        return R.ok(systemAppService.users(page, Math.min(pageSize, 200), keyword));
    }

    @PostMapping("/users")
    @PreAuthorize("hasAuthority('system:user')")
    public R<SysUser> create(@Valid @RequestBody UserDTO dto) {
        return R.ok(systemAppService.createUser(dto));
    }

    @PutMapping("/users/{id}/status")
    @PreAuthorize("hasAuthority('system:user')")
    public R<Void> status(@PathVariable String id, @RequestParam String status) {
        systemAppService.updateStatus(id, status);
        return R.ok();
    }

    @PutMapping("/users/{id}/password")
    @PreAuthorize("hasAuthority('system:user')")
    public R<Void> password(@PathVariable String id, @RequestBody PasswordDTO dto) {
        systemAppService.resetPassword(id, dto.getPassword());
        return R.ok();
    }

    @GetMapping("/users/{id}/roles")
    @PreAuthorize("hasAuthority('system:user')")
    public R<List<String>> userRoles(@PathVariable String id) {
        return R.ok(systemAppService.userRoles(id));
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAnyAuthority('system:role','system:user')")
    public R<List<SysRole>> roles() {
        return R.ok(systemAppService.roles());
    }

    @PutMapping("/roles/{id}/permissions")
    @PreAuthorize("hasAuthority('system:role')")
    public R<Void> rolePermissions(@PathVariable String id, @RequestBody List<String> permIds) {
        systemAppService.updateRolePermissions(id, permIds);
        return R.ok();
    }

    @GetMapping("/permissions")
    @PreAuthorize("hasAnyAuthority('system:role','system:user')")
    public R<List<SysPermission>> permissions() {
        return R.ok(systemAppService.permissions());
    }

    @Data
    public static class PasswordDTO {
        private String password;
    }
}
