package com.company.sdp.module.m4script.controller;

import com.company.sdp.common.R;
import com.company.sdp.module.m4script.application.ScriptService;
import com.company.sdp.module.m4script.dto.ScriptDtos;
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
 * 迭代四 M4.1：脚本工作台（script:view 查看 / script:manage 管理与试运行）。
 * 流程：新建/编辑草稿 → 静态安全检查 → 沙箱试运行 → 提交审批（检查门禁）→ 审批中心审核 → 生效供 AI_SCRIPT 执行。
 */
@RestController
@RequestMapping("/api/v1/scripts")
@RequiredArgsConstructor
public class ScriptController {

    private final ScriptService scriptService;

    @GetMapping
    @PreAuthorize("hasAuthority('script:view')")
    public R<List<Map<String, Object>>> list(@RequestParam(required = false) String keyword,
                                             @RequestParam(required = false) String status,
                                             @RequestParam(required = false) String demandId) {
        return R.ok(scriptService.list(keyword, status, demandId));
    }

    @GetMapping("/runtime")
    @PreAuthorize("hasAuthority('script:view')")
    public R<Map<String, Object>> runtime() {
        return R.ok(scriptService.runtimeInfo());
    }

    /** 可绑定凭证选择器（sandbox-credential-vault）：仅摘要不含明文；启用、未过期且支持沙箱注入。 */
    @GetMapping("/credentials")
    @PreAuthorize("hasAuthority('script:view')")
    public R<List<Map<String, Object>>> bindableCredentials(@RequestParam(defaultValue = "100") int limit) {
        return R.ok(scriptService.bindableCredentials(limit));
    }

    /** 未保存草稿的内联静态检查（不落库）。 */
    @PostMapping("/check")
    @PreAuthorize("hasAuthority('script:manage')")
    public R<Map<String, Object>> checkInline(@RequestBody ScriptDtos.CheckRequest req) {
        return R.ok(scriptService.checkInline(req));
    }

    @GetMapping("/{scriptId}")
    @PreAuthorize("hasAuthority('script:view')")
    public R<Map<String, Object>> detail(@PathVariable String scriptId) {
        return R.ok(scriptService.detail(scriptId));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('script:manage')")
    public R<Map<String, Object>> create(@RequestBody ScriptDtos.ScriptRequest req) {
        return R.ok(scriptService.create(req));
    }

    @PutMapping("/{scriptId}")
    @PreAuthorize("hasAuthority('script:manage')")
    public R<Map<String, Object>> update(@PathVariable String scriptId, @RequestBody ScriptDtos.ScriptRequest req) {
        return R.ok(scriptService.update(scriptId, req));
    }

    @DeleteMapping("/{scriptId}")
    @PreAuthorize("hasAuthority('script:manage')")
    public R<Void> delete(@PathVariable String scriptId) {
        scriptService.delete(scriptId);
        return R.ok();
    }

    /** AI 改稿建议：自然语言局部改稿，返回原文/建议稿/变更说明供 diff 对比；不落库、不自动保存/执行。 */
    @PostMapping("/{scriptId}/ai-rewrite")
    @PreAuthorize("hasAuthority('script:manage')")
    public R<Map<String, Object>> aiRewrite(@PathVariable String scriptId,
                                            @RequestBody(required = false) ScriptDtos.AiRewriteRequest req) {
        return R.ok(scriptService.aiRewrite(scriptId, req));
    }

    /** 对已保存脚本执行静态安全检查（可携带 content 检查未保存修订；落检查报告，内容一致时刷新检查快照）。 */
    @PostMapping("/{scriptId}/check")
    @PreAuthorize("hasAuthority('script:manage')")
    public R<Map<String, Object>> check(@PathVariable String scriptId,
                                        @RequestBody(required = false) Map<String, Object> body) {
        String content = body != null && body.get("content") instanceof String s ? s : null;
        return R.ok(scriptService.check(scriptId, content, "workbench"));
    }

    /** 沙箱试运行（dry_run）：同步等待任务结束并返回结果预览/错误信息，同时落试运行记录。 */
    @PostMapping("/{scriptId}/dry-run")
    @PreAuthorize("hasAuthority('script:manage')")
    public R<Map<String, Object>> dryRun(@PathVariable String scriptId,
                                         @RequestBody(required = false) ScriptDtos.DryRunRequest req) {
        return R.ok(scriptService.dryRun(scriptId, req == null ? new ScriptDtos.DryRunRequest() : req));
    }

    @GetMapping("/{scriptId}/runs")
    @PreAuthorize("hasAuthority('script:view')")
    public R<List<Map<String, Object>>> runs(@PathVariable String scriptId,
                                             @RequestParam(defaultValue = "20") int limit) {
        return R.ok(scriptService.runs(scriptId, limit));
    }

    @PostMapping("/{scriptId}/runs/{runId}/cancel")
    @PreAuthorize("hasAuthority('script:manage')")
    public R<Map<String, Object>> cancelRun(@PathVariable String scriptId, @PathVariable String runId) {
        return R.ok(scriptService.cancelRun(scriptId, runId));
    }

    /** 提交审批：门禁校验当前内容静态检查通过（无 error 级问题），通过后进入审批中心 SCRIPT 待办。 */
    @PostMapping("/{scriptId}/submit-approval")
    @PreAuthorize("hasAuthority('script:manage')")
    public R<Map<String, Object>> submitApproval(@PathVariable String scriptId,
                                                 @RequestBody(required = false) ScriptDtos.SubmitRequest req) {
        return R.ok(scriptService.submitApproval(scriptId, req == null ? null : req.getOpinion()));
    }

    @GetMapping("/{scriptId}/versions")
    @PreAuthorize("hasAuthority('script:view')")
    public R<List<Map<String, Object>>> versions(@PathVariable String scriptId) {
        return R.ok(scriptService.versions(scriptId));
    }

    @GetMapping("/{scriptId}/versions/{versionId}")
    @PreAuthorize("hasAuthority('script:view')")
    public R<Map<String, Object>> versionDetail(@PathVariable String scriptId, @PathVariable String versionId) {
        return R.ok(scriptService.versionDetail(scriptId, versionId));
    }

    @PostMapping("/{scriptId}/versions/{versionId}/restore")
    @PreAuthorize("hasAuthority('script:manage')")
    public R<Map<String, Object>> restore(@PathVariable String scriptId, @PathVariable String versionId,
                                          @RequestBody(required = false) ScriptDtos.RestoreRequest req) {
        return R.ok(scriptService.restoreVersion(scriptId, versionId, req == null ? null : req.getChangeNote()));
    }

    @PostMapping("/{scriptId}/disable")
    @PreAuthorize("hasAuthority('script:manage')")
    public R<Map<String, Object>> disable(@PathVariable String scriptId) {
        return R.ok(scriptService.disable(scriptId));
    }
}
