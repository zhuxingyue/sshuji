package com.company.sdp.module.result.application;

import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m1demand.domain.DemandStateMachine;
import com.company.sdp.module.result.infrastructure.ResultRepository;
import com.company.sdp.module.webhook.application.WebhookService;
import com.company.sdp.module.worker.domain.QualityChecker;
import com.company.sdp.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 迭代四 M4.1 批次二（蓝图 ai-result-ingest）：平台唯一受控入库入口。
 *
 * <p>两条调用路径共用 {@link IngestPipeline}：
 * <ul>
 *   <li>采集执行链（{@link #ingestTable}）：CollectExecutor 按结果表调用，复用映射/去重/质量/加密/水位/touch；
 *       若携带沙箱产物（artifact sha256）则按 (traceId, artifactSha256, tableKey) 幂等，重复提交不重复写入。</li>
 *   <li>结果包正式契约（{@link #ingest}）：AI/沙箱/外部产物以统一结果包提交
 *       （schema + rows + watermarkHint + artifact 引用 + 预览行脱敏），入库前校验归属、需求生效状态、
 *       映射完整性、行数上限与产物 TTL；来源标注 exec_type（默认 ai_generated）。</li>
 * </ul>
 * 原始产物由 sandbox-service 按 TTL 回收，平台侧记录 artifact_expires_at 并在入库时拒绝过期产物。
 */
@Slf4j
@Service
public class IngestService {

    private static final Set<String> INGESTIBLE_STATUS = Set.of(
            DemandStateMachine.DEVELOPING, DemandStateMachine.COLLECTING, DemandStateMachine.DONE);
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-f]{64}$");
    private static final int PREVIEW_LIMIT = 5;
    private static final String DEFAULT_JOB_ID = "INGEST";
    private static final String DEFAULT_EXEC_TYPE = "ai_generated";

    private final DemandApi demandApi;
    private final IngestPipeline pipeline;
    private final ResultRepository resultRepository;
    private final QualityChecker qualityChecker;
    private final WebhookService webhookService;
    private final JdbcTemplate bizJdbc;
    private final ObjectMapper objectMapper;
    private final int maxEnvelopeRows;

    public IngestService(DemandApi demandApi, IngestPipeline pipeline, ResultRepository resultRepository,
                         QualityChecker qualityChecker, WebhookService webhookService,
                         @Qualifier("bizJdbcTemplate") JdbcTemplate bizJdbc, ObjectMapper objectMapper,
                         @Value("${sdp.ingest.max-envelope-rows:5000}") int maxEnvelopeRows) {
        this.demandApi = demandApi;
        this.pipeline = pipeline;
        this.resultRepository = resultRepository;
        this.qualityChecker = qualityChecker;
        this.webhookService = webhookService;
        this.bizJdbc = bizJdbc;
        this.objectMapper = objectMapper;
        this.maxEnvelopeRows = maxEnvelopeRows > 0 ? maxEnvelopeRows : 5000;
    }

    /** 沙箱/产物引用：sha256 必填（大小写不敏感），bytes/expiresAt 可空；expiresAt 为 TTL 回收时间。 */
    public record ArtifactMeta(String sha256, Long bytes, String expiresAt) {
    }

    public record ArtifactRef(String sha256, Long bytes, String expiresAt) {
    }

    /** 统一结果包契约：schema 描述字段结构，rows 为结构化行，watermarkHint 为水位提示，preview 不外泄未脱敏值。 */
    public record ResultEnvelope(Object schema, List<Map<String, Object>> rows,
                                 List<Map<String, Object>> previewRows, String watermarkHint,
                                 List<String> warnings, ArtifactRef artifact) {
    }

    public record EnvelopeCommand(String demandId, String jobId, String batchNo, String traceId,
                                  String execType, String sourceType, String operatorId) {
    }

    public record EnvelopeResult(boolean duplicate, String ingestId, String demandId, String traceId,
                                 String artifactSha256, String jobId, String batchNo, String execType,
                                 String sourceType, String status, int totalRows, int validRows,
                                 int invalidRows, int duplicateRows, BigDecimal qualityScore,
                                 boolean qualityPassed, String watermark,
                                 List<Map<String, Object>> preview, List<String> warnings) {
    }

    /** 采集执行链单结果表入库命令（由 CollectExecutor 组装，已完成需求授权与结果表映射选择）。 */
    public record TableIngestCommand(String demandId, String demandName, String resultTableName, String tableKey,
                                     List<DemandApi.Mapping> mappings, List<Map<String, Object>> cleanRows,
                                     String jobId, String batchNo, String traceId, String watermark,
                                     LocalDateTime collectTime, String execType, String sourceType,
                                     ArtifactMeta artifact) {
    }

    // ------------------------------------------------------------------ 采集执行链：单结果表入库

    /**
     * 采集执行链受控入库：统一走 IngestPipeline；携带沙箱产物时按幂等键登记/校验，
     * 重复提交（同 traceId + artifact sha256 + tableKey 已成功）直接返回 skippedAllDuplicate 不重复写结果表。
     */
    public IngestPipeline.TableOutcome ingestTable(TableIngestCommand cmd,
                                                   Map<String, IngestPipeline.TableContext> tableCache,
                                                   int previewLimit) {
        String tableKey = DemandApi.normalizeTableKey(cmd.tableKey());
        IngestPipeline.TableCommand pipelineCmd = new IngestPipeline.TableCommand(
                cmd.demandId(), cmd.demandName(), cmd.resultTableName(), tableKey, cmd.mappings(),
                cmd.cleanRows(), cmd.jobId(), cmd.batchNo(), cmd.traceId(), cmd.watermark(), cmd.collectTime());
        boolean hasArtifact = cmd.artifact() != null && StringUtils.hasText(cmd.artifact().sha256());
        if (!hasArtifact) {
            return pipeline.ingestTable(pipelineCmd, tableCache, previewLimit);
        }
        String sha = normalizeSha(cmd.artifact().sha256());
        validateArtifactTtl(cmd.artifact());
        String traceId = StringUtils.hasText(cmd.traceId()) ? cmd.traceId().trim() : Ids.traceId();
        Claim claim = claimRecord(cmd.demandId(), cmd.jobId(), cmd.batchNo(), traceId, sha,
                cmd.artifact().bytes(), cmd.artifact().expiresAt(), tableKey,
                execTypeOf(cmd.execType()), cmd.sourceType(), currentUserIdOrNull());
        if (claim.duplicate()) {
            IngestRecord existing = claim.existing();
            int dup = existing == null ? 0 : existing.duplicateRows();
            return new IngestPipeline.TableOutcome(tableKey, true, 0, 0, dup,
                    0, 0, 0, List.of(), 0, 0);
        }
        try {
            IngestPipeline.TableOutcome outcome = pipeline.ingestTable(pipelineCmd, tableCache, previewLimit);
            markSucceeded(claim.ingestId(), outcome.writtenRows(), outcome.validCount(), outcome.invalidCount(),
                    outcome.duplicateCount(), null, null, cmd.watermark());
            return outcome;
        } catch (Exception e) {
            markFailed(claim.ingestId(), e);
            throw e;
        }
    }

    // ------------------------------------------------------------------ 结果包正式契约：外部统一入库

    /**
     * 统一结果包入库：校验需求存在且生效、提交人归属、映射完整性、行数上限与产物 TTL，
     * 经 IngestPipeline 写结果表并计算质量/发布 Webhook；幂等键 traceId + artifact sha256（+ tableKey）。
     */
    public EnvelopeResult ingest(EnvelopeCommand cmd, ResultEnvelope envelope) {
        if (cmd == null || envelope == null) {
            throw BizException.badRequest("结果包参数不能为空");
        }
        String demandId = trimToNull(cmd.demandId());
        if (demandId == null) {
            throw BizException.badRequest("demandId 不能为空");
        }
        String traceId = trimToNull(cmd.traceId());
        if (traceId == null) {
            throw BizException.badRequest("traceId 不能为空（幂等键组成部分）");
        }
        DemandApi.Snapshot demand = demandApi.load(demandId);
        if (demand == null) {
            throw BizException.notFound("需求不存在：" + demandId);
        }
        if (!INGESTIBLE_STATUS.contains(demand.status())) {
            throw BizException.conflict("需求未生效（当前状态：" + demand.status()
                    + "），仅「开发中/采集中/已完成」需求允许结果包入库");
        }
        // 归属校验：本人或管理员；无登录上下文（服务身份）时退化为按 operatorId 与需求负责人比对
        if (SecurityUtils.currentOrNull() != null) {
            SecurityUtils.assertOwnerOrAdmin(demand.ownerId(), "仅需求负责人或管理员可提交结果包入库");
        } else if (!StringUtils.hasText(cmd.operatorId()) || !cmd.operatorId().trim().equals(demand.ownerId())) {
            throw BizException.forbidden("仅需求负责人或管理员可提交结果包入库");
        }
        List<Map<String, Object>> rows = envelope.rows() == null ? List.of() : envelope.rows();
        if (rows.size() > maxEnvelopeRows) {
            throw BizException.badRequest("结果包行数 " + rows.size() + " 超过单包上限 " + maxEnvelopeRows);
        }
        validateSchema(envelope.schema());
        ArtifactMeta artifact = resolveArtifact(envelope.artifact(), rows);
        List<DemandApi.Mapping> allMappings = demandApi.mappings(demandId, demand.version());
        if (allMappings.isEmpty()) {
            throw BizException.conflict("需求未配置字段映射：" + demandId);
        }
        String batchNo = trimToNull(cmd.batchNo());
        if (batchNo == null) {
            batchNo = Ids.batchNo(demandId);
        }
        String jobId = trimToNull(cmd.jobId());
        if (jobId == null) {
            jobId = DEFAULT_JOB_ID;
        }
        String execType = execTypeOf(cmd.execType());
        String sourceType = StringUtils.hasText(cmd.sourceType()) ? cmd.sourceType().trim() : demand.sourceType();
        String watermark = trimToNull(envelope.watermarkHint());
        LocalDateTime now = LocalDateTime.now();
        Map<String, IngestPipeline.TableContext> tableCache = new LinkedHashMap<>();
        List<String> claimedIds = new ArrayList<>();
        int totalRows = 0;
        int validRows = 0;
        int invalidRows = 0;
        int duplicateRows = 0;
        int qualityTotal = 0;
        int qualityPass = 0;
        List<Map<String, Object>> preview = new ArrayList<>();
        String primaryIngestId = null;
        IngestRecord duplicateRecord = null;
        boolean allDuplicate = true;

        Map<String, List<Map<String, Object>>> grouped = rows.isEmpty()
                ? new LinkedHashMap<>(Map.of("", List.of()))
                : IngestPipeline.splitByTable(rows);
        for (Map.Entry<String, List<Map<String, Object>>> entry : grouped.entrySet()) {
            String tableKey = IngestPipeline.resolveTableKey(entry.getKey(), allMappings);
            List<DemandApi.Mapping> tableMappings = DemandApi.forTable(allMappings, tableKey);
            if (tableMappings.isEmpty()) {
                throw BizException.conflict(missingMappingMessage(tableKey, allMappings));
            }
            assertMappingComplete(tableMappings);
            Claim claim = claimRecord(demandId, jobId, batchNo, traceId, artifact.sha256(), artifact.bytes(),
                    artifact.expiresAt(), tableKey, execType, sourceType, cmd.operatorId());
            if (primaryIngestId == null) {
                primaryIngestId = claim.ingestId();
            }
            if (claim.duplicate()) {
                duplicateRecord = claim.existing();
                continue;
            }
            allDuplicate = false;
            claimedIds.add(claim.ingestId());
            try {
                IngestPipeline.TableOutcome outcome = null;
                List<Map<String, Object>> cleanRows = IngestPipeline.stripMarkers(entry.getValue());
                if (!cleanRows.isEmpty()) {
                    IngestPipeline.TableCommand pipelineCmd = new IngestPipeline.TableCommand(
                            demandId, demand.demandName(), demand.resultTableName(), tableKey, tableMappings,
                            cleanRows, jobId, batchNo, traceId, watermark, now);
                    outcome = pipeline.ingestTable(pipelineCmd, tableCache,
                            Math.max(0, PREVIEW_LIMIT - preview.size()));
                }
                int written = outcome == null ? 0 : outcome.writtenRows();
                int validCount = outcome == null ? 0 : outcome.validCount();
                int invalidCount = outcome == null ? 0 : outcome.invalidCount();
                int dupCount = outcome == null ? 0 : outcome.duplicateCount();
                int qTotal = outcome == null ? 0 : outcome.qualityTotal();
                int qPass = outcome == null ? 0 : outcome.qualityPass();
                totalRows += written;
                validRows += validCount;
                invalidRows += invalidCount;
                duplicateRows += dupCount;
                qualityTotal += qTotal;
                qualityPass += qPass;
                if (outcome != null && outcome.preview() != null) {
                    for (Map<String, Object> p : outcome.preview()) {
                        if (preview.size() >= PREVIEW_LIMIT) {
                            break;
                        }
                        preview.add(p);
                    }
                }
                markSucceeded(claim.ingestId(), written, validCount, invalidCount, dupCount,
                        null, null, watermark);
            } catch (Exception e) {
                markFailed(claim.ingestId(), e);
                throw e;
            }
        }

        BigDecimal qualityScore = BigDecimal.valueOf(100);
        boolean qualityPassed = true;
        if (allDuplicate && duplicateRecord != null) {
            totalRows = duplicateRecord.totalRows();
            validRows = duplicateRecord.validRows();
            invalidRows = duplicateRecord.invalidRows();
            duplicateRows = duplicateRecord.duplicateRows();
            qualityScore = duplicateRecord.qualityScore() == null ? BigDecimal.valueOf(100) : duplicateRecord.qualityScore();
            qualityPassed = duplicateRecord.qualityPassed() == null || duplicateRecord.qualityPassed();
        } else if (totalRows > 0) {
            QualityChecker.QualityOutcome quality = qualityChecker.evaluateCounts(qualityTotal, qualityPass);
            qualityScore = quality.score();
            qualityPassed = quality.passed();
            resultRepository.insertQualityResult(demandId, truncate(jobId, 32), truncate(batchNo, 32),
                    quality.total(), quality.pass(), quality.fail(), quality.score(), quality.passed());
            try {
                webhookService.publishResultReady(demandId, demand.demandName(), jobId, "结果包入库",
                        batchNo, traceId, totalRows, validRows, duplicateRows, invalidRows,
                        quality.score(), quality.passed(), now);
            } catch (Exception e) {
                log.warn("Webhook result.ready 发布失败 demandId={} traceId={}: {}", demandId, traceId, e.getMessage());
            }
        }
        for (String ingestId : claimedIds) {
            updateRecordQuality(ingestId, qualityScore, qualityPassed);
        }
        if (allDuplicate) {
            log.info("结果包重复提交，跳过重复写入 demandId={} traceId={} artifact={}",
                    demandId, traceId, shortSha(artifact.sha256()));
        }
        return new EnvelopeResult(allDuplicate, primaryIngestId, demandId, traceId, artifact.sha256(),
                jobId, batchNo, execType, sourceType, "SUCCEEDED", totalRows, validRows, invalidRows,
                duplicateRows, qualityScore, qualityPassed, watermark, preview,
                envelope.warnings() == null ? List.of() : envelope.warnings());
    }

    // ------------------------------------------------------------------ 幂等台账

    private record Claim(String ingestId, boolean duplicate, IngestRecord existing) {
    }

    private record IngestRecord(String ingestId, String status, int totalRows, int validRows, int invalidRows,
                                int duplicateRows, BigDecimal qualityScore, Boolean qualityPassed) {
    }

    private Claim claimRecord(String demandId, String jobId, String batchNo, String traceId, String artifactSha,
                              Long artifactBytes, String artifactExpiresAt, String tableKey, String execType,
                              String sourceType, String operatorId) {
        String ingestId = Ids.id("ING");
        LocalDateTime expiresAt = parseDateTime(artifactExpiresAt);
        int inserted;
        try {
            inserted = bizJdbc.update("INSERT IGNORE INTO result_ingest_record (ingest_id, tenant_id, demand_id, job_id, "
                            + "batch_no, trace_id, artifact_sha256, table_key, exec_type, source_type, status, "
                            + "artifact_bytes, artifact_expires_at, operator_id, create_time, update_time) "
                            + "VALUES (?, 'default', ?, ?, ?, ?, ?, ?, ?, ?, 'PROCESSING', ?, ?, ?, NOW(3), NOW(3))",
                    ingestId, demandId, truncate(trimToNull(jobId) == null ? DEFAULT_JOB_ID : jobId.trim(), 64),
                    truncate(trimToNull(batchNo), 64), truncate(traceId, 64), artifactSha, truncate(tableKey, 64),
                    truncate(execType, 32), truncate(sourceType, 32), artifactBytes,
                    expiresAt == null ? null : Timestamp.valueOf(expiresAt), truncate(operatorId, 32));
        } catch (Exception e) {
            throw new IllegalStateException("结果入库台账写入失败：" + e.getMessage(), e);
        }
        if (inserted > 0) {
            return new Claim(ingestId, false, null);
        }
        IngestRecord existing = findRecord(traceId, artifactSha, tableKey);
        if (existing == null) {
            throw BizException.conflict("入库幂等记录冲突，请重试");
        }
        if ("SUCCEEDED".equals(existing.status())) {
            log.info("结果包重复提交，跳过重复写入 demandId={} traceId={} artifact={} table={}",
                    demandId, shortSha(artifactSha), traceId, tableKey.isEmpty() ? "默认" : tableKey);
            return new Claim(existing.ingestId(), true, existing);
        }
        if (!"FAILED".equals(existing.status())) {
            throw BizException.conflict("相同结果包正在入库中（traceId=" + traceId + "），请稍后重试");
        }
        int claimed = bizJdbc.update("UPDATE result_ingest_record SET status = 'PROCESSING', error_message = NULL, "
                + "update_time = NOW(3) WHERE ingest_id = ? AND status = 'FAILED'", existing.ingestId());
        if (claimed == 0) {
            throw BizException.conflict("相同结果包正在入库中（traceId=" + traceId + "），请稍后重试");
        }
        return new Claim(existing.ingestId(), false, null);
    }

    private IngestRecord findRecord(String traceId, String artifactSha, String tableKey) {
        List<Map<String, Object>> list = bizJdbc.queryForList(
                "SELECT ingest_id AS ingestId, status, total_rows AS totalRows, valid_rows AS validRows, "
                        + "invalid_rows AS invalidRows, duplicate_rows AS duplicateRows, "
                        + "quality_score AS qualityScore, quality_passed AS qualityPassed "
                        + "FROM result_ingest_record WHERE trace_id = ? AND artifact_sha256 = ? AND table_key = ? LIMIT 1",
                traceId, artifactSha, tableKey);
        if (list.isEmpty()) {
            return null;
        }
        Map<String, Object> r = list.get(0);
        return new IngestRecord(
                str(r.get("ingestId")), str(r.get("status")),
                intOf(r.get("totalRows")), intOf(r.get("validRows")),
                intOf(r.get("invalidRows")), intOf(r.get("duplicateRows")),
                decimalOf(r.get("qualityScore")), boolOf(r.get("qualityPassed")));
    }

    private void markSucceeded(String ingestId, int totalRows, int validRows, int invalidRows, int duplicateRows,
                               BigDecimal qualityScore, Boolean qualityPassed, String watermark) {
        try {
            bizJdbc.update("UPDATE result_ingest_record SET status = 'SUCCEEDED', total_rows = ?, valid_rows = ?, "
                            + "invalid_rows = ?, duplicate_rows = ?, quality_score = ?, quality_passed = ?, "
                            + "watermark = ?, error_message = NULL, update_time = NOW(3) WHERE ingest_id = ?",
                    totalRows, validRows, invalidRows, duplicateRows, qualityScore,
                    qualityPassed == null ? null : (qualityPassed ? 1 : 0),
                    truncate(watermark, 128), ingestId);
        } catch (Exception e) {
            log.warn("结果入库台账成功状态回写失败 ingestId={}: {}", ingestId, e.getMessage());
        }
    }

    private void updateRecordQuality(String ingestId, BigDecimal qualityScore, boolean qualityPassed) {
        try {
            bizJdbc.update("UPDATE result_ingest_record SET quality_score = ?, quality_passed = ?, update_time = NOW(3) "
                    + "WHERE ingest_id = ?", qualityScore, qualityPassed ? 1 : 0, ingestId);
        } catch (Exception e) {
            log.warn("结果入库台账质量回写失败 ingestId={}: {}", ingestId, e.getMessage());
        }
    }

    private void markFailed(String ingestId, Exception e) {
        try {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            bizJdbc.update("UPDATE result_ingest_record SET status = 'FAILED', error_message = ?, update_time = NOW(3) "
                    + "WHERE ingest_id = ?", truncate(msg, 512), ingestId);
        } catch (Exception ex) {
            log.warn("结果入库台账失败状态回写失败 ingestId={}: {}", ingestId, ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ 结果包校验

    private void validateSchema(Object schema) {
        if (schema == null) {
            return;
        }
        if (!(schema instanceof List<?> || schema instanceof Map<?, ?> || schema instanceof String)) {
            throw BizException.badRequest("结果包 schema 必须为字段数组、对象或 JSON 描述");
        }
    }

    private ArtifactMeta resolveArtifact(ArtifactRef ref, List<Map<String, Object>> rows) {
        if (ref != null && StringUtils.hasText(ref.sha256())) {
            String sha = normalizeSha(ref.sha256());
            if (ref.bytes() != null && ref.bytes() < 0) {
                throw BizException.badRequest("artifact.bytes 不能为负数");
            }
            validateArtifactTtl(new ArtifactMeta(sha, ref.bytes(), ref.expiresAt()));
            return new ArtifactMeta(sha, ref.bytes(), ref.expiresAt());
        }
        // 未携带产物引用：以结果行规范化 JSON 的内容摘要作为幂等键，保证重复提交可识别
        return new ArtifactMeta(sha256Json(rows), null, null);
    }

    private void validateArtifactTtl(ArtifactMeta artifact) {
        if (artifact == null || !StringUtils.hasText(artifact.expiresAt())) {
            return;
        }
        LocalDateTime expiresAt = parseDateTime(artifact.expiresAt());
        if (expiresAt == null) {
            throw BizException.badRequest("artifact.expiresAt 时间格式不合法（支持 ISO-8601 或 yyyy-MM-dd HH:mm:ss）");
        }
        if (expiresAt.isBefore(LocalDateTime.now())) {
            throw BizException.conflict("沙箱产物已过期（TTL 到期于 " + expiresAt + "），请重新执行沙箱任务后再入库");
        }
    }

    private String normalizeSha(String raw) {
        String sha = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!SHA256_PATTERN.matcher(sha).matches()) {
            throw BizException.badRequest("artifact.sha256 必须为 64 位十六进制 SHA-256");
        }
        return sha;
    }

    private void assertMappingComplete(List<DemandApi.Mapping> mappings) {
        List<String> missing = new ArrayList<>();
        for (DemandApi.Mapping m : mappings) {
            if (!StringUtils.hasText(m.sourceField()) && !StringUtils.hasText(m.defaultValue())) {
                missing.add(m.resultField());
            }
        }
        if (!missing.isEmpty()) {
            throw BizException.conflict("技术映射不完整，以下字段缺少源字段或默认值："
                    + String.join("、", missing) + "；请补全技术映射后再入库");
        }
    }

    private String missingMappingMessage(String tableKey, List<DemandApi.Mapping> allMappings) {
        String configured = allMappings.stream()
                .map(m -> DemandApi.normalizeTableKey(m.tableKey()))
                .filter(k -> !k.isEmpty())
                .distinct()
                .reduce((a, b) -> a + "、" + b)
                .orElse("");
        return "结果表未配置字段映射：" + (tableKey.isEmpty() ? "默认表" : tableKey)
                + (configured.isEmpty() ? "" : "（需求已配置的结果表 key：" + configured + "）");
    }

    private String sha256Json(List<Map<String, Object>> rows) {
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(rows == null ? List.of() : rows);
            return sha256Hex(bytes);
        } catch (Exception e) {
            throw new IllegalStateException("结果包摘要计算失败", e);
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 计算失败", e);
        }
    }

    // ------------------------------------------------------------------ 工具方法

    private static String execTypeOf(String raw) {
        return StringUtils.hasText(raw) ? truncate(raw.trim(), 16) : DEFAULT_EXEC_TYPE;
    }

    private static String currentUserIdOrNull() {
        var principal = SecurityUtils.currentOrNull();
        return principal == null ? null : principal.getUserId();
    }

    private static String shortSha(String sha) {
        return sha == null ? "" : sha.substring(0, Math.min(12, sha.length()));
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static int intOf(Object o) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return o == null ? 0 : Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static BigDecimal decimalOf(Object o) {
        if (o instanceof BigDecimal b) {
            return b;
        }
        if (o instanceof Number n) {
            return BigDecimal.valueOf(n.doubleValue());
        }
        if (o == null) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Boolean boolOf(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Boolean b) {
            return b;
        }
        if (o instanceof Number n) {
            return n.intValue() != 0;
        }
        String s = String.valueOf(o).trim();
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

    private static LocalDateTime parseDateTime(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String s = raw.trim();
        try {
            return LocalDateTime.ofInstant(Instant.parse(s), ZoneId.systemDefault());
        } catch (Exception ignored) {
            // 尝试其它格式
        }
        try {
            return OffsetDateTime.parse(s).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        } catch (Exception ignored) {
            // 尝试其它格式
        }
        try {
            return LocalDateTime.parse(s.replace(' ', 'T'));
        } catch (Exception ignored) {
            return null;
        }
    }
}
