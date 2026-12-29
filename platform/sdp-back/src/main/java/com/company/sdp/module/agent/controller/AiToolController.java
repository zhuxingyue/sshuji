package com.company.sdp.module.agent.controller;

import com.company.sdp.common.R;
import com.company.sdp.module.agent.application.AgentToolService;
import com.company.sdp.module.agent.dto.AiToolRequests;
import com.company.sdp.module.result.application.IngestService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 迭代三：Agent 服务工具接口（/api/v1/ai-tools/**）。
 * 仅由 AgentToolAuthFilter 校验服务令牌后授予 ROLE_AGENT 访问，与站内 JWT / 开放 API HMAC 相互隔离。
 */
@RestController
@RequestMapping("/api/v1/ai-tools")
@RequiredArgsConstructor
@PreAuthorize("hasRole('AGENT')")
public class AiToolController {

    private final AgentToolService agentToolService;
    private final IngestService ingestService;

    @GetMapping("/demands/{demandId}")
    public R<Map<String, Object>> demand(@PathVariable String demandId) {
        return R.ok(agentToolService.loadDemand(demandId));
    }

    @GetMapping("/sources/{sourceId}/schema")
    public R<Map<String, Object>> sourceSchema(@PathVariable String sourceId) {
        return R.ok(agentToolService.loadSourceSchema(sourceId));
    }

    @PostMapping("/trace")
    public R<Map<String, Object>> trace(@RequestBody AiToolRequests.Trace req) {
        return R.ok(agentToolService.recordTrace(req));
    }

    @PostMapping("/script-drafts")
    public R<Map<String, Object>> scriptDraft(@RequestBody AiToolRequests.ScriptDraft req) {
        return R.ok(agentToolService.saveScriptDraft(req));
    }

    @PostMapping("/mapping-drafts")
    public R<Map<String, Object>> mappingDraft(@RequestBody AiToolRequests.MappingDraft req) {
        return R.ok(agentToolService.saveMappingDraft(req));
    }

    @PostMapping("/submit-approval")
    public R<Map<String, Object>> submitApproval(@RequestBody AiToolRequests.ApprovalSubmit req) {
        return R.ok(agentToolService.submitApproval(req));
    }

    @PostMapping("/quota/consume")
    public R<Map<String, Object>> consumeQuota(@RequestBody AiToolRequests.QuotaConsume req) {
        return R.ok(agentToolService.consumeQuota(req));
    }

    /** 迭代四：对话式 AI 统一工具执行入口（按真实用户上下文鉴权，高危需 confirmedByUser=true）。 */
    @PostMapping("/execute")
    public R<Map<String, Object>> execute(@RequestBody AiToolRequests.ToolExecute req) {
        return R.ok(agentToolService.executeTool(req));
    }

    /**
     * 迭代四 M4.1 批次二（ai-result-ingest）：统一结果包受控入库入口。
     * 平台唯一入库链路（幂等键 traceId + artifact sha256），AI/沙箱产物禁止旁路直写结果表。
     */
    @PostMapping("/result-envelopes")
    public R<IngestService.EnvelopeResult> resultEnvelope(@RequestBody AiToolRequests.ResultEnvelope req) {
        IngestService.EnvelopeCommand cmd = new IngestService.EnvelopeCommand(
                req.demandId(), req.jobId(), req.batchNo(), req.traceId(),
                req.execType(), req.sourceType(), req.operatorId());
        IngestService.ArtifactRef ref = req.artifact() == null ? null
                : new IngestService.ArtifactRef(req.artifact().sha256(), req.artifact().bytes(),
                req.artifact().expiresAt());
        IngestService.ResultEnvelope envelope = new IngestService.ResultEnvelope(
                req.schema(), req.rows(), req.previewRows(), req.watermarkHint(), req.warnings(), ref);
        return R.ok(ingestService.ingest(cmd, envelope));
    }
}
