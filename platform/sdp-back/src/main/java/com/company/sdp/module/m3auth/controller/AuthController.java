package com.company.sdp.module.m3auth.controller;

import com.company.sdp.common.BizException;
import com.company.sdp.common.R;
import com.company.sdp.module.m3auth.application.AuthAppService;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.security.JwtService;
import com.company.sdp.security.SecurityUtils;
import com.company.sdp.security.UserPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthAppService authAppService;
    private final JwtService jwtService;

    @PostMapping("/login")
    public R<Map<String, Object>> login(@Valid @RequestBody LoginDTO dto) {
        UserPrincipal principal = authAppService.authenticate(dto.getUsername(), dto.getPassword());
        String token = jwtService.issue(principal);
        Map<String, Object> result = new HashMap<>();
        result.put("token", token);
        result.put("expiresIn", jwtService.getExpireMillis() / 1000);
        result.put("user", principal);
        return R.ok(result);
    }

    @GetMapping("/me")
    public R<UserPrincipal> me() {
        UserPrincipal current = SecurityUtils.current();
        return R.ok(authAppService.loadPrincipal(current.getUserId()));
    }

    @GetMapping("/accounts")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('system:user')")
    public R<java.util.List<SysUser>> accounts() {
        return R.ok(authAppService.listUsers());
    }

    @Data
    public static class LoginDTO {
        @NotBlank(message = "用户名不能为空")
        private String username;
        @NotBlank(message = "密码不能为空")
        private String password;
    }
}
