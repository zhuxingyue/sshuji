package com.company.sdp.module.governance.controller;

import com.company.sdp.common.R;
import com.company.sdp.module.governance.application.AiEvalReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 迭代四 M4.1 批次二（ai-eval-scale / L-03）：AI 评测报告查询接口。
 * 按 模型 / 提示词版本 / 技能版本 / 样本批次 回看评测结果与门禁结论（完整看板归入 M10 ai-governance-console）。
 */
@RestController
@RequestMapping("/api/v1/ai-governance")
@RequiredArgsConstructor
public class AiGovernanceController {

    private final AiEvalReportService aiEvalReportService;

    @GetMapping("/eval-reports")
    @PreAuthorize("hasAuthority('script:view')")
    public R<Map<String, Object>> evalReports(@RequestParam(required = false) Integer limit) {
        return R.ok(aiEvalReportService.listReports(limit));
    }
}
