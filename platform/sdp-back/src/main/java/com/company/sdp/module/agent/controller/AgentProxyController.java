package com.company.sdp.module.agent.controller;

import com.company.sdp.common.R;
import com.company.sdp.module.agent.application.AgentChatService;
import com.company.sdp.module.agent.application.AgentProxyService;
import com.company.sdp.module.agent.application.AgentSessionService;
import com.company.sdp.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 迭代三：站内 AI 助手代理接口（/api/v1/agent/**）。
 * 与 /api/v1/ai-tools/**（Agent 服务专用令牌 X-Agent-Token）相互隔离：
 * 站内用户走 JWT + 功能权限，转发至 agent-service 并记录真实用户审计。
 */
@RestController
@RequestMapping("/api/v1/agent")
@RequiredArgsConstructor
public class AgentProxyController {

    private final AgentProxyService agentProxyService;
    private final AgentChatService agentChatService;
    private final AgentSessionService agentSessionService;

    @GetMapping("/health")
    @PreAuthorize("hasAuthority('demand:view')")
    public R<Map<String, Object>> health() {
        return R.ok(agentProxyService.health());
    }

    @PostMapping("/run")
    @PreAuthorize("hasAnyAuthority('demand:edit','demand:create','demand:mapping_edit')")
    public R<Map<String, Object>> run(@RequestBody(required = false) RunRequest req, HttpServletRequest request) {
        String demandId = req == null ? null : req.demandId();
        return R.ok(agentProxyService.run(demandId, request.getHeader("X-Trace-Id")));
    }

    @PostMapping("/submit")
    @PreAuthorize("hasAnyAuthority('demand:edit','demand:create','demand:mapping_edit')")
    public R<Map<String, Object>> submit(@RequestBody(required = false) SubmitRequest req,
                                         HttpServletRequest request) {
        SubmitRequest body = req == null ? new SubmitRequest(null, null, null, null) : req;
        String traceId = body.traceId() != null && !body.traceId().isBlank()
                ? body.traceId() : request.getHeader("X-Trace-Id");
        return R.ok(agentProxyService.submit(body.bizType(), body.bizId(), body.confirmedByUser(), traceId));
    }

    /**
     * 迭代四：流式对话（SSE）。请求经 JWT 鉴权后由服务端转发 agent-service，
     * 并把 assistant 文本/工具步骤/确认卡片聚合落库（agent_session / agent_message）。
     */
    @PostMapping("/chat")
    @PreAuthorize("isAuthenticated()")
    public void chat(@RequestBody(required = false) ChatRequest req, HttpServletResponse response) {
        ChatRequest body = req == null ? new ChatRequest(null, null, null, null) : req;
        String contextType = body.context() == null ? null : body.context().type();
        String contextId = body.context() == null ? null : body.context().id();
        agentChatService.chatStream(body.sessionId(), body.message(), body.roleCode(),
                contextType, contextId, response);
    }

    @GetMapping("/sessions")
    @PreAuthorize("isAuthenticated()")
    public R<?> sessions(@RequestParam(required = false) String keyword) {
        return R.ok(agentSessionService.listSessions(SecurityUtils.userId(), 50, keyword));
    }

    @GetMapping("/sessions/{id}")
    @PreAuthorize("isAuthenticated()")
    public R<Map<String, Object>> sessionDetail(@PathVariable String id) {
        return R.ok(agentSessionService.detail(id, SecurityUtils.userId()));
    }

    /** 会话重命名（迭代三 P2 收尾：会话治理）。 */
    @PatchMapping("/sessions/{id}")
    @PreAuthorize("isAuthenticated()")
    public R<Map<String, Object>> renameSession(@PathVariable String id,
                                                @RequestBody(required = false) RenameRequest req) {
        RenameRequest body = req == null ? new RenameRequest(null) : req;
        return R.ok(agentSessionService.renameSession(id, SecurityUtils.userId(), body.title()));
    }

    /** 会话置顶/取消置顶。 */
    @PostMapping("/sessions/{id}/pin")
    @PreAuthorize("isAuthenticated()")
    public R<Map<String, Object>> pinSession(@PathVariable String id,
                                             @RequestBody(required = false) PinRequest req) {
        PinRequest body = req == null ? new PinRequest(Boolean.TRUE) : req;
        return R.ok(agentSessionService.pinSession(id, SecurityUtils.userId(),
                !Boolean.FALSE.equals(body.pinned())));
    }

    /** 导出会话为 Markdown 文件。 */
    @GetMapping("/sessions/{id}/export")
    @PreAuthorize("isAuthenticated()")
    public void exportSession(@PathVariable String id, HttpServletResponse response) throws IOException {
        String markdown = agentSessionService.exportMarkdown(id, SecurityUtils.userId());
        response.setContentType("text/markdown;charset=UTF-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("Content-Disposition", "attachment; filename=\"ai-session-" + id + ".md\"");
        response.getWriter().write(markdown);
    }

    /** 当前用户 AI 对话用量（今日配额 + 最近按日 Token 消耗）。 */
    @GetMapping("/usage")
    @PreAuthorize("isAuthenticated()")
    public R<Map<String, Object>> usage(@RequestParam(required = false, defaultValue = "7") int days) {
        return R.ok(agentChatService.usage(SecurityUtils.userId(), days));
    }

    @DeleteMapping("/sessions/{id}")
    @PreAuthorize("isAuthenticated()")
    public R<Void> deleteSession(@PathVariable String id) {
        agentSessionService.deleteSession(id, SecurityUtils.userId());
        return R.ok();
    }

    /** 用户在界面二次确认高危工具后执行（工具层再次校验 confirmedByUser 与真实用户权限）。 */
    @PostMapping("/confirm")
    @PreAuthorize("isAuthenticated()")
    public R<Map<String, Object>> confirm(@RequestBody(required = false) ConfirmRequest req) {
        ConfirmRequest body = req == null ? new ConfirmRequest(null, null, null) : req;
        return R.ok(agentChatService.confirm(body.sessionId(), body.tool(), body.args()));
    }

    public record RunRequest(String demandId) {
    }

    public record SubmitRequest(String bizType, String bizId, Boolean confirmedByUser, String traceId) {
    }

    public record ContextRef(String type, String id) {
    }

    public record ChatRequest(String sessionId, String message, String roleCode, ContextRef context) {
    }

    public record ConfirmRequest(String sessionId, String tool, Map<String, Object> args) {
    }

    public record RenameRequest(String title) {
    }

    public record PinRequest(Boolean pinned) {
    }
}
