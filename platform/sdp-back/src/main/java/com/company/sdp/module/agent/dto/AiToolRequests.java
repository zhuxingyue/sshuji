package com.company.sdp.module.agent.dto;

import java.util.List;
import java.util.Map;

/**
 * 迭代三：Agent 服务调用平台 /api/v1/ai-tools/** 的入参模型。
 * 字段与《Phase2.5-迭代三Agent独立服务实施方案》4.1 契约保持一致。
 */
public final class AiToolRequests {

    private AiToolRequests() {
    }

    public record Trace(String traceId, Integer seq, String stage, String demandId, String inputRef,
                        String promptVersion, String skillVersion, String model, Integer tokens,
                        String outputRef) {
    }

    public record ScriptDraft(String demandId, String name, String language, String content,
                              List<String> dependencyManifest, Map<String, Object> params,
                              String traceId) {
    }

    public record MappingDraft(String demandId, List<MappingItem> mappings, String traceId) {
    }

    /** 字段映射草稿项：bizMeaning 选填，为空时默认取 resultField（目标字段）。 */
    public record MappingItem(String resultField, String sourceField, String dataType, String transformRule,
                              String validateRule, String defaultValue, Boolean required, String tableKey,
                              String bizMeaning) {
    }

    public record ApprovalSubmit(String bizType, String bizId, Boolean confirmedByUser, String opinion,
                                 String traceId) {
    }

    /** Token 配额消费：scope 建议传 demandId，按日累计（Redis 计数）。 */
    public record QuotaConsume(String scope, Integer tokens) {
    }

    /**
     * 迭代四：对话式工具统一执行入口。
     * tool 为工具名，args 为工具参数；高危写操作必须由用户在界面二次确认后传 confirmedByUser=true。
     */
    public record ToolExecute(String tool, Map<String, Object> args, Boolean confirmedByUser, String traceId) {
    }

    /**
     * 迭代四 M4.1 批次二（ai-result-ingest）：统一结果包入库请求。
     * 携带 schema + rows + watermarkHint + artifact 引用（sha256/bytes/expiresAt），
     * 幂等键 traceId + artifact sha256，由 IngestService 做归属/生效状态/映射完整性校验后受控入库。
     */
    public record ResultEnvelope(String demandId, String jobId, String batchNo, String traceId,
                                 String execType, String sourceType, String operatorId,
                                 Object schema, List<Map<String, Object>> rows,
                                 List<Map<String, Object>> previewRows, String watermarkHint,
                                 List<String> warnings, ArtifactRef artifact) {
    }

    public record ArtifactRef(String sha256, Long bytes, String expiresAt) {
    }
}
