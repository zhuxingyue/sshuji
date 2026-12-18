package com.company.sdp.module.openapi.security;

import com.company.sdp.common.BizException;
import com.company.sdp.common.ErrorCode;
import com.company.sdp.common.R;
import com.company.sdp.module.openapi.application.OpenApiGuardService;
import com.company.sdp.module.openapi.entity.ApiCredential;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 开放 API 网关过滤器：仅拦截 /open-api/**。
 * 验签（HMAC-SHA256）→ 限流/配额 → X-Request-Id 幂等回放；通过后把 appKey 写入请求属性供控制器读取。
 */
@Component
@RequiredArgsConstructor
public class OpenApiAuthFilter extends OncePerRequestFilter {

    public static final String ATTR_APP_KEY = "sdp.openApiAppKey";
    public static final String ATTR_CREDENTIAL = "sdp.openApiCredential";

    private final OpenApiGuardService guardService;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null || !path.startsWith("/open-api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        CachedBodyRequestWrapper req = request instanceof CachedBodyRequestWrapper wrapped
                ? wrapped : new CachedBodyRequestWrapper(request);
        byte[] body = req.getBody();
        ApiCredential credential;
        try {
            credential = guardService.authenticate(req, body);
        } catch (BizException e) {
            writeFail(response, httpStatusOf(e.getCode()), e.getCode(), e.getMessage());
            return;
        } catch (Exception e) {
            writeFail(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    ErrorCode.SERVER_ERROR.getCode(), "开放 API 鉴权异常：" + e.getMessage());
            return;
        }
        req.setAttribute(ATTR_APP_KEY, credential.getAppKey());
        req.setAttribute(ATTR_CREDENTIAL, credential);

        String requestId = request.getHeader(OpenApiGuardService.HEADER_REQUEST_ID);
        if (StringUtils.hasText(requestId)) {
            String cached = guardService.findIdempotent(credential.getAppKey(), requestId);
            if (cached != null) {
                replay(response, cached);
                return;
            }
        }

        ContentCachingResponseWrapper resp = new ContentCachingResponseWrapper(response);
        chain.doFilter(req, resp);
        byte[] content = resp.getContentAsByteArray();
        if (StringUtils.hasText(requestId) && content.length > 0) {
            String payload = resp.getStatus() + ":" + Base64.getEncoder().encodeToString(content);
            guardService.saveIdempotent(credential.getAppKey(), requestId, payload);
        }
        resp.copyBodyToResponse();
    }

    private void replay(HttpServletResponse response, String cached) throws IOException {
        int sep = cached.indexOf(':');
        if (sep <= 0) {
            response.getWriter().write(cached);
            return;
        }
        int status = Integer.parseInt(cached.substring(0, sep));
        byte[] body = Base64.getDecoder().decode(cached.substring(sep + 1));
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getOutputStream().write(body);
    }

    private void writeFail(HttpServletResponse response, int httpStatus, int code, String message) throws IOException {
        response.setStatus(httpStatus);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(R.fail(code, message)));
    }

    private int httpStatusOf(int code) {
        if (code == ErrorCode.UNAUTHORIZED.getCode()) {
            return HttpServletResponse.SC_UNAUTHORIZED;
        }
        if (code == ErrorCode.FORBIDDEN.getCode()) {
            return HttpServletResponse.SC_FORBIDDEN;
        }
        if (code == ErrorCode.NOT_FOUND.getCode()) {
            return HttpServletResponse.SC_NOT_FOUND;
        }
        if (code == ErrorCode.RATE_LIMITED.getCode()) {
            return 429;
        }
        return HttpServletResponse.SC_BAD_REQUEST;
    }

    /** 缓存请求体，保证验签读取后控制器仍可继续读取。 */
    public static class CachedBodyRequestWrapper extends HttpServletRequestWrapper {

        private final byte[] body;

        public CachedBodyRequestWrapper(HttpServletRequest request) throws IOException {
            super(request);
            this.body = request.getInputStream().readAllBytes();
        }

        public byte[] getBody() {
            return body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    // 同步读取，无需异步监听
                }

                @Override
                public int read() {
                    return in.read();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
