package com.company.sdp.module.agent.security;

import com.company.sdp.common.ErrorCode;
import com.company.sdp.common.R;
import com.company.sdp.security.UserPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * 迭代三/四：Agent 服务专用鉴权过滤器，仅拦截 /api/v1/ai-tools/**。
 * 与站内 JWT、开放 API 的 HMAC 相互独立：校验 X-Agent-Token 与 sdp.agent-tools.token（SDP_AGENT_TOKEN）。
 * 未配置令牌时返回 503（拒绝服务而非放行）；校验通过授予 ROLE_AGENT。
 * 迭代四：若请求携带经服务令牌签名的用户上下文（X-Agent-User-Context / X-Agent-User-Sig），
 * 验签后以真实 UserPrincipal 作为主体（同时保留 ROLE_AGENT），供工具层按真实用户权限与归属校验；
 * 未携带时保持旧的服务身份（兼容既有生成链路）。
 */
@Component
@RequiredArgsConstructor
public class AgentToolAuthFilter extends OncePerRequestFilter {

    public static final String HEADER_AGENT_TOKEN = "X-Agent-Token";

    private final ObjectMapper objectMapper;
    private final AgentContextService agentContextService;

    @Value("${sdp.agent-tools.token:}")
    private String expectedToken;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null || !path.startsWith("/api/v1/ai-tools/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!StringUtils.hasText(expectedToken)) {
            writeFail(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    ErrorCode.UNAVAILABLE.getCode(), "未配置 Agent 服务令牌（SDP_AGENT_TOKEN）");
            return;
        }
        String provided = request.getHeader(HEADER_AGENT_TOKEN);
        if (!StringUtils.hasText(provided) || !constantTimeEquals(provided, expectedToken)) {
            writeFail(response, HttpServletResponse.SC_UNAUTHORIZED,
                    ErrorCode.UNAUTHORIZED.getCode(), "Agent 服务令牌无效");
            return;
        }
        String ctxHeader = request.getHeader(AgentContextService.HEADER_CONTEXT);
        String ctxSig = request.getHeader(AgentContextService.HEADER_SIG);
        boolean hasContext = StringUtils.hasText(ctxHeader) || StringUtils.hasText(ctxSig);
        UserPrincipal principal = null;
        if (hasContext) {
            principal = agentContextService.verify(ctxHeader, ctxSig);
            if (principal == null) {
                writeFail(response, HttpServletResponse.SC_UNAUTHORIZED,
                        ErrorCode.UNAUTHORIZED.getCode(), "Agent 用户上下文签名无效");
                return;
            }
        }
        UsernamePasswordAuthenticationToken auth;
        if (principal != null) {
            List<SimpleGrantedAuthority> authorities = new ArrayList<>();
            authorities.add(new SimpleGrantedAuthority("ROLE_AGENT"));
            if (principal.getRoles() != null) {
                principal.getRoles().forEach(r -> authorities.add(new SimpleGrantedAuthority(r)));
            }
            if (principal.getPermissions() != null) {
                principal.getPermissions().forEach(p -> authorities.add(new SimpleGrantedAuthority(p)));
            }
            auth = new UsernamePasswordAuthenticationToken(principal, null, authorities);
        } else {
            auth = new UsernamePasswordAuthenticationToken(
                    "agent-service", null, List.of(new SimpleGrantedAuthority("ROLE_AGENT")));
        }
        SecurityContextHolder.getContext().setAuthentication(auth);
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private void writeFail(HttpServletResponse response, int httpStatus, int code, String message)
            throws IOException {
        response.setStatus(httpStatus);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(R.fail(code, message)));
    }
}
