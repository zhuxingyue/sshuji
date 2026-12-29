package com.company.sdp.module.governance.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 迭代四 M4.1 批次二（ai-eval-scale / L-03）：AI 评测报告归档查询。
 * 读取 agent-service 归档的评测报告（.tmp/eval-reports/*.json），按
 * 模型 / 提示词版本 / 技能版本 / 样本批次 展示指标与门禁结论；
 * 报告与样本均为脱敏内容（不回传任何原始样例值或凭据）。
 */
@Slf4j
@Service
public class AiEvalReportService {

    private final ObjectMapper objectMapper;
    private final Path reportsDir;

    public AiEvalReportService(ObjectMapper objectMapper,
                               @Value("${sdp.ai.eval-reports-dir:}") String configuredDir) {
        this.objectMapper = objectMapper;
        this.reportsDir = resolveDir(configuredDir);
    }

    /** 报告目录：优先配置 sdp.ai.eval-reports-dir，否则按常见启动目录探测 agent-service/.tmp/eval-reports。 */
    private static Path resolveDir(String configured) {
        if (StringUtils.hasText(configured)) {
            return Paths.get(configured.trim()).toAbsolutePath().normalize();
        }
        List<Path> candidates = List.of(
                Paths.get("..", "agent-service", ".tmp", "eval-reports"),
                Paths.get("agent-service", ".tmp", "eval-reports"),
                Paths.get("platform", "agent-service", ".tmp", "eval-reports"));
        for (Path candidate : candidates) {
            Path abs = candidate.toAbsolutePath().normalize();
            if (Files.isDirectory(abs)) {
                return abs;
            }
        }
        return candidates.get(0).toAbsolutePath().normalize();
    }

    /** 评测报告列表（最新优先）：latest 单独返回，reports 为归档历史摘要。 */
    public Map<String, Object> listReports(Integer limit) {
        int max = limit == null || limit <= 0 ? 20 : Math.min(limit, 100);
        List<Map<String, Object>> reports = new ArrayList<>();
        Map<String, Object> latest = null;
        if (!Files.isDirectory(reportsDir)) {
            return emptyResult(latest);
        }
        try (Stream<Path> files = Files.list(reportsDir)) {
            List<Path> jsonFiles = files
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .toList();
            for (Path file : jsonFiles) {
                Map<String, Object> report = readReport(file);
                if (report == null) {
                    continue;
                }
                if ("latest.json".equals(file.getFileName().toString())) {
                    latest = report;
                } else {
                    reports.add(summaryOf(report));
                }
            }
        } catch (Exception e) {
            log.warn("读取 AI 评测报告目录失败 dir={}: {}", reportsDir, e.getMessage());
            return emptyResult(latest);
        }
        reports.sort(Comparator.comparing(
                (Map<String, Object> r) -> String.valueOf(r.getOrDefault("generatedAt", ""))).reversed());
        List<Map<String, Object>> limited = reports.size() > max ? reports.subList(0, max) : reports;
        if (latest == null && !reports.isEmpty()) {
            latest = readReport(reportsDir.resolve(String.valueOf(reports.get(0).get("file"))));
            if (latest != null) {
                latest = summaryOf(latest);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reportsDir", reportsDir.toString());
        out.put("count", reports.size());
        out.put("latest", latest);
        out.put("reports", limited);
        return out;
    }

    private Map<String, Object> emptyResult(Map<String, Object> latest) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reportsDir", reportsDir.toString());
        out.put("count", 0);
        out.put("latest", latest);
        out.put("reports", List.of());
        out.put("message", "尚无评测报告，请先在 agent-service 执行 npm run test:eval（或 test:gate）");
        return out;
    }

    private Map<String, Object> readReport(Path file) {
        try {
            Map<String, Object> report = objectMapper.readValue(file.toFile(),
                    new TypeReference<LinkedHashMap<String, Object>>() {
                    });
            report.putIfAbsent("file", file.getFileName().toString());
            return report;
        } catch (Exception e) {
            log.warn("解析 AI 评测报告失败 file={}: {}", file.getFileName(), e.getMessage());
            return null;
        }
    }

    /** 列表摘要：保留指标/门禁/版本维度，不携带逐样本失败明细。 */
    private Map<String, Object> summaryOf(Map<String, Object> report) {
        Map<String, Object> summary = new LinkedHashMap<>();
        for (String key : List.of("reportId", "generatedAt", "sampleBatch", "sampleCount", "samplesByType",
                "model", "promptVersion", "skillVersion", "metrics", "bySourceType", "thresholds",
                "pass", "issues", "file")) {
            if (report.containsKey(key)) {
                summary.put(key, report.get(key));
            }
        }
        return summary;
    }
}
