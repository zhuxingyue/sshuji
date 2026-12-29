package com.company.sdp.module.m4script.application;

import com.company.sdp.common.BizException;
import com.company.sdp.module.m4script.infrastructure.SandboxClient;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 迭代四 M4.1：沙箱任务编排与台账。
 * - 提交 → 轮询到终态（SUCCEEDED/FAILED/TIMEOUT/CANCELLED）→ 读取结果包（Result Envelope）
 * - execute 模式或行数超内联上限时从产物区拉取 JSONL 行并按 maxRows 截断
 * - 所有沙箱任务落 sandbox_task 台账（task_id 幂等），供试运行与任务执行追溯
 */
@Slf4j
@Service
public class SandboxExecutionService {

    private static final Set<String> TERMINAL = Set.of("SUCCEEDED", "FAILED", "TIMEOUT", "CANCELLED");

    public record SubmitSpec(String runtime, String mode, String script, Map<String, Object> params,
                             List<Map<String, Object>> inputRows, List<String> dependencyManifest,
                             List<String> networkWhitelist, Integer timeoutMs, String bizType, String bizId,
                             String scriptId, String traceId, int maxRows, long maxWaitMs,
                             Map<String, Object> credential) {
    }

    public record Outcome(String taskId, String status, String errorCode, String error,
                          Map<String, Object> result, List<Map<String, Object>> rows, int rowCount,
                          Integer durationMs, List<String> warnings, Map<String, Object> artifact,
                          Object schema, Object watermarkHint, List<Map<String, Object>> previewRows) {

        public boolean succeeded() {
            return "SUCCEEDED".equals(status);
        }
    }

    private final SandboxClient client;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate bizJdbc;
    private final long pollIntervalMs;
    private final long maxWaitMs;

    public SandboxExecutionService(SandboxClient client, ObjectMapper objectMapper,
                                   @Qualifier("bizJdbcTemplate") JdbcTemplate bizJdbc,
                                   @Value("${sdp.sandbox.poll-interval-ms:300}") long pollIntervalMs,
                                   @Value("${sdp.sandbox.max-wait-ms:150000}") long maxWaitMs) {
        this.client = client;
        this.objectMapper = objectMapper;
        this.bizJdbc = bizJdbc;
        this.pollIntervalMs = pollIntervalMs > 0 ? pollIntervalMs : 300L;
        this.maxWaitMs = maxWaitMs > 0 ? maxWaitMs : 150000L;
    }

    public boolean enabled() {
        return client.enabled();
    }

    public String baseUrl() {
        return client.baseUrl();
    }

    /** 沙箱健康摘要（不抛异常，供工作台侧栏展示）。 */
    public Map<String, Object> health() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", client.enabled());
        if (!client.enabled()) {
            out.put("available", false);
            out.put("message", "沙箱未启用");
            return out;
        }
        try {
            Map<String, Object> h = client.health();
            out.putAll(h);
            out.put("available", "ok".equals(String.valueOf(h.get("status"))));
            out.put("baseUrl", client.baseUrl());
            return out;
        } catch (BizException e) {
            out.put("available", false);
            out.put("status", "down");
            out.put("message", e.getMessage());
            return out;
        }
    }

    /**
     * 提交并等待任务终态。静默拒绝（422）抛 SandboxClient.SandboxRejectedException；
     * 服务不可用/超时等抛 BizException(50301)；任务级失败通过 Outcome 返回（status/errorCode/error）。
     */
    public Outcome submitAndWait(SubmitSpec spec) {
        String taskId;
        long started = System.currentTimeMillis();
        Map<String, Object> submitted = client.submit(new SandboxClient.TaskRequest(
                spec.runtime(), spec.mode(), spec.script(), spec.params(), spec.inputRows(),
                spec.dependencyManifest(), spec.networkWhitelist(), spec.timeoutMs(), spec.credential()));
        taskId = submitted.get("taskId") == null ? null : String.valueOf(submitted.get("taskId"));
        if (!StringUtils.hasText(taskId)) {
            throw new BizException(com.company.sdp.common.ErrorCode.UNAVAILABLE, "沙箱服务未返回任务ID");
        }
        insertLedger(taskId, spec, "QUEUED");

        long timeoutMs = spec.timeoutMs() == null ? 30000L : spec.timeoutMs().longValue();
        long wait = Math.min(maxWaitMs, Math.max(spec.maxWaitMs() > 0 ? spec.maxWaitMs() : 0L, timeoutMs + 15000L));
        long deadline = started + wait;
        Map<String, Object> taskMap = null;
        while (true) {
            try {
                taskMap = client.task(taskId);
            } catch (BizException e) {
                updateLedger(taskId, "FAILED", "POLL_FAILED", e.getMessage(), null, null, null);
                return failure(taskId, "FAILED", "POLL_FAILED", "查询沙箱任务失败：" + e.getMessage(), null);
            }
            String status = str(taskMap.get("status"));
            if (TERMINAL.contains(status)) {
                break;
            }
            if (System.currentTimeMillis() >= deadline) {
                try {
                    client.cancel(taskId);
                } catch (Exception ignored) {
                    // 任务可能刚好结束
                }
                updateLedger(taskId, "TIMEOUT", "WAIT_TIMEOUT", "等待沙箱任务超时", null, null, null);
                return failure(taskId, "TIMEOUT", "WAIT_TIMEOUT", "等待沙箱任务超时", null);
            }
            sleep(Math.min(pollIntervalMs, 2000L));
        }

        String status = str(taskMap.get("status"));
        String errorCode = strOrNull(taskMap.get("errorCode"));
        String error = strOrNull(taskMap.get("error"));
        Integer durationMs = intOf(taskMap.get("durationMs"));
        if (!"SUCCEEDED".equals(status)) {
            updateLedger(taskId, status, errorCode, error, intOf(taskMap.get("rowCount")), durationMs, null);
            return failure(taskId, status, errorCode, error, durationMs);
        }

        Map<String, Object> result;
        try {
            result = client.result(taskId);
        } catch (BizException e) {
            updateLedger(taskId, "FAILED", "RESULT_UNAVAILABLE", e.getMessage(), null, durationMs, null);
            return failure(taskId, "FAILED", "RESULT_UNAVAILABLE", e.getMessage(), durationMs);
        }

        int rowCount = intOf(result.get("rowCount")) == null ? 0 : intOf(result.get("rowCount"));
        List<String> warnings = strList(result.get("warnings"));
        Map<String, Object> artifact = asMap(result.get("artifact"));
        List<Map<String, Object>> previewRows = SandboxClient.maps(result.get("previewRows"));
        List<Map<String, Object>> rows = new ArrayList<>();
        if (result.get("rows") instanceof List<?>) {
            rows.addAll(SandboxClient.maps(result.get("rows")));
        } else if (artifact != null) {
            try {
                rows.addAll(parseJsonl(client.artifact(taskId), spec.maxRows()));
            } catch (BizException e) {
                updateLedger(taskId, "FAILED", "ARTIFACT_UNAVAILABLE", e.getMessage(), rowCount, durationMs, artifact);
                return failure(taskId, "FAILED", "ARTIFACT_UNAVAILABLE", e.getMessage(), durationMs);
            }
        }
        if (rows.size() > spec.maxRows()) {
            rows = new ArrayList<>(rows.subList(0, spec.maxRows()));
        }
        Integer finalDuration = durationMs == null ? intOf(result.get("durationMs")) : durationMs;
        updateLedger(taskId, status, null, null, rowCount, finalDuration, artifact);
        return new Outcome(taskId, status, null, null, result, rows, rowCount, finalDuration,
                warnings, artifact, result.get("schema"), result.get("watermarkHint"), previewRows);
    }

    /** 取消任务（同步更新台账；沙箱侧已结束则忽略冲突）。 */
    public Map<String, Object> cancel(String taskId) {
        if (!StringUtils.hasText(taskId)) {
            throw BizException.badRequest("taskId 不能为空");
        }
        Map<String, Object> resp = client.cancel(taskId);
        String status = str(resp.get("status"));
        if (TERMINAL.contains(status)) {
            updateLedger(taskId, status, strOrNull(resp.get("errorCode")), strOrNull(resp.get("error")),
                    intOf(resp.get("rowCount")), intOf(resp.get("durationMs")), null);
        }
        return resp;
    }

    private Outcome failure(String taskId, String status, String errorCode, String error, Integer durationMs) {
        return new Outcome(taskId, status, errorCode, error, null, List.of(), 0, durationMs,
                List.of(), null, null, null, List.of());
    }

    private List<Map<String, Object>> parseJsonl(String jsonl, int maxRows) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (!StringUtils.hasText(jsonl)) {
            return rows;
        }
        for (String line : jsonl.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                Map<String, Object> row = objectMapper.readValue(trimmed,
                        new TypeReference<LinkedHashMap<String, Object>>() {
                        });
                rows.add(row);
            } catch (Exception e) {
                throw BizException.conflict("沙箱产物行解析失败：" + e.getMessage());
            }
            if (rows.size() >= maxRows) {
                break;
            }
        }
        return rows;
    }

    private void insertLedger(String taskId, SubmitSpec spec, String status) {
        try {
            bizJdbc.update("INSERT IGNORE INTO sandbox_task (task_id, biz_type, biz_id, trace_id, script_id, runtime, mode, "
                            + "status, create_time, update_time) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(3), NOW(3))",
                    taskId, spec.bizType(), truncate(spec.bizId(), 64), truncate(spec.traceId(), 64),
                    truncate(spec.scriptId(), 32), spec.runtime(),
                    StringUtils.hasText(spec.mode()) ? spec.mode() : "dry_run", status);
        } catch (Exception e) {
            log.warn("沙箱任务台账写入失败 taskId={}: {}", taskId, e.getMessage());
        }
    }

    private void updateLedger(String taskId, String status, String errorCode, String error, Integer rowCount,
                              Integer durationMs, Map<String, Object> artifact) {
        try {
            String sha = artifact == null ? null : strOrNull(artifact.get("sha256"));
            Number bytes = artifact == null ? null : asNumber(artifact.get("bytes"));
            Timestamp expiresAt = artifact == null ? null : parseTimestamp(strOrNull(artifact.get("expiresAt")));
            bizJdbc.update("UPDATE sandbox_task SET status = ?, error_code = ?, error_message = ?, row_count = ?, "
                            + "duration_ms = ?, artifact_sha256 = ?, artifact_bytes = ?, artifact_expires_at = ?, "
                            + "update_time = NOW(3) WHERE task_id = ?",
                    truncate(status, 16), truncate(errorCode, 32), truncate(error, 1024), rowCount, durationMs,
                    sha, bytes == null ? null : bytes.longValue(), expiresAt, taskId);
        } catch (Exception e) {
            log.warn("沙箱任务台账更新失败 taskId={}: {}", taskId, e.getMessage());
        }
    }

    private static Timestamp parseTimestamp(String iso) {
        if (!StringUtils.hasText(iso)) {
            return null;
        }
        try {
            Instant instant = Instant.parse(iso);
            return Timestamp.valueOf(LocalDateTime.ofInstant(instant, ZoneId.systemDefault()));
        } catch (Exception e) {
            return null;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(com.company.sdp.common.ErrorCode.UNAVAILABLE, "等待沙箱任务被中断");
        }
    }

    private static Map<String, Object> asMap(Object raw) {
        if (raw instanceof Map<?, ?> m) {
            Map<String, Object> typed = new LinkedHashMap<>();
            m.forEach((k, v) -> typed.put(String.valueOf(k), v));
            return typed;
        }
        return null;
    }

    private static List<String> strList(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o != null) {
                    out.add(String.valueOf(o));
                }
            }
        }
        return out;
    }

    private static Number asNumber(Object o) {
        if (o instanceof Number n) {
            return n;
        }
        if (o == null) {
            return null;
        }
        try {
            return Long.valueOf(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer intOf(Object o) {
        Number n = asNumber(o);
        return n == null ? null : n.intValue();
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String strOrNull(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() > max ? s.substring(0, max) : s;
    }
}
