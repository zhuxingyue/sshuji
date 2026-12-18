package com.company.sdp.config;

import com.company.sdp.common.ErrorCode;
import com.company.sdp.module.agent.security.AgentToolAuthFilter;
import com.company.sdp.module.openapi.security.OpenApiAuthFilter;
import com.company.sdp.security.JwtAuthFilter;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.nio.charset.StandardCharsets;

/**
 * 站内入口：JWT 无状态认证 + 方法级 RBAC（@PreAuthorize("hasAuthority('demand:create')")）。
 * 开放 API（/open-api/**）：API Key + HMAC 验签网关（OpenApiAuthFilter），不经 JWT；
 * Agent 服务工具接口（/api/v1/ai-tools/**）：X-Agent-Token 服务令牌（AgentToolAuthFilter），不经 JWT；
 * SSO 回调与入口（/api/v1/auth/sso/**）为公开路径。
 */
@Configuration
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;
    private final OpenApiAuthFilter openApiAuthFilter;
    private final AgentToolAuthFilter agentToolAuthFilter;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .cors(cors -> {
                })
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // /api/v1/public/**：富文本图片内联读，img 无法携带 JWT，靠 HMAC 签名鉴权
                        .requestMatchers("/api/v1/auth/login", "/api/v1/auth/sso/**", "/api/v1/public/**",
                                "/open-api/**", "/actuator/health", "/actuator/health/**", "/error")
                        .permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> write(res, HttpServletResponse.SC_UNAUTHORIZED,
                                ErrorCode.UNAUTHORIZED.getCode(), "未登录或登录已过期"))
                        .accessDeniedHandler((req, res, ex) -> write(res, HttpServletResponse.SC_FORBIDDEN,
                                ErrorCode.FORBIDDEN.getCode(), "无权限执行该操作")))
                .addFilterBefore(openApiAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(agentToolAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private void write(HttpServletResponse res, int httpStatus, int code, String message) throws java.io.IOException {
        res.setStatus(httpStatus);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.getWriter().write("{\"code\":" + code + ",\"message\":\"" + message + "\",\"data\":null}");
    }
}
