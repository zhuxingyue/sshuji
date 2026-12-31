package com.company.sdp.module.result.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.result.application.ResultAppService;
import com.company.sdp.module.result.application.ResultColumnPrefService;
import com.company.sdp.module.result.entity.ExportRecord;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/results")
@RequiredArgsConstructor
public class ResultController {

    private final ResultAppService resultAppService;
    private final ResultColumnPrefService resultColumnPrefService;

    @GetMapping
    @PreAuthorize("hasAuthority('result:view')")
    public R<PageResult<Map<String, Object>>> page(
            @RequestParam String demandId,
            @RequestParam(required = false) String tableKey,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime start,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime end,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime lastTime,
            @RequestParam(required = false) Long lastId,
            @RequestParam(defaultValue = "20") int pageSize) {
        return R.ok(resultAppService.page(demandId, tableKey, start, end, lastTime, lastId, Math.min(pageSize, 200)));
    }

    @GetMapping("/tables")
    @PreAuthorize("hasAuthority('result:view')")
    public R<List<Map<String, Object>>> tables() {
        return R.ok(resultAppService.tables());
    }

    @GetMapping("/mapping")
    @PreAuthorize("hasAuthority('result:view')")
    public R<List<Map<String, Object>>> mapping(@RequestParam String demandId,
                                               @RequestParam(required = false) String tableKey) {
        return R.ok(resultAppService.mapping(demandId, tableKey));
    }

    /** 当前用户在某结果表的字段显示偏好（未保存过 saved=false，前端回退默认前 12 项）。 */
    @GetMapping("/columns/pref")
    @PreAuthorize("hasAuthority('result:view')")
    public R<Map<String, Object>> columnPref(@RequestParam String demandId,
                                             @RequestParam(required = false) String tableKey) {
        return R.ok(resultColumnPrefService.get(demandId, tableKey));
    }

    /** 保存字段显示偏好：仅接受该结果表真实存在的列，刷新或重新登录后据此恢复。 */
    @PutMapping("/columns/pref")
    @PreAuthorize("hasAuthority('result:view')")
    public R<Map<String, Object>> saveColumnPref(@RequestBody ColumnPrefDTO dto) {
        return R.ok(resultColumnPrefService.save(dto.getDemandId(), dto.getTableKey(), dto.getColumns()));
    }

    /** 历史需求补建结果表并回填（幂等），仅管理者可执行。 */
    @PostMapping("/tables/sync")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public R<Map<String, Object>> syncTables() {
        return R.ok(resultAppService.syncTables());
    }

    @GetMapping("/{demandId}/detail/{resultId}")
    @PreAuthorize("hasAuthority('result:view')")
    public R<Map<String, Object>> detail(@PathVariable String demandId, @PathVariable long resultId,
                                         @RequestParam(required = false) String tableKey) {
        return R.ok(resultAppService.detail(demandId, tableKey, resultId));
    }

    @GetMapping("/quality")
    @PreAuthorize("hasAuthority('result:view')")
    public R<List<Map<String, Object>>> quality(@RequestParam String demandId) {
        return R.ok(resultAppService.quality(demandId));
    }

    @GetMapping("/stats")
    @PreAuthorize("hasAuthority('result:view')")
    public R<Map<String, Object>> stats() {
        return R.ok(resultAppService.stats());
    }

    /** 导出：必须登记用途与共享范围，并按需求声明的用途/共享上限与出境评估结论校验。 */
    @PostMapping("/export")
    @PreAuthorize("hasAuthority('result:export')")
    public R<Map<String, Object>> export(@RequestBody ExportDTO dto) {
        return R.ok(resultAppService.export(dto.getDemandId(), dto.getTableKey(), dto.getStart(), dto.getEnd(),
                dto.getPurpose(), dto.getShareScope(), Boolean.TRUE.equals(dto.getCrossBorder())));
    }

    @GetMapping("/exports")
    @PreAuthorize("hasAuthority('result:export')")
    public R<List<ExportRecord>> exports(@RequestParam(required = false) String demandId) {
        return R.ok(resultAppService.exports(demandId));
    }

    @GetMapping("/exports/{exportId}/url")
    @PreAuthorize("hasAuthority('result:export')")
    public R<Map<String, Object>> exportUrl(@PathVariable String exportId) {
        return R.ok(resultAppService.exportUrl(exportId));
    }

    @Data
    public static class ColumnPrefDTO {
        private String demandId;
        private String tableKey;
        /** 已勾选展示的物理列名（前端选择器口径） */
        private List<String> columns;
    }

    @Data
    public static class ExportDTO {
        private String demandId;
        private String tableKey;
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
        private LocalDateTime start;
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
        private LocalDateTime end;
        /** 导出用途（必填，需在需求声明的允许用途内） */
        private String purpose;
        /** 本次共享范围（必填，不得超过需求声明上限） */
        private String shareScope;
        /** 本次导出是否涉及数据出境（需需求已声明出境且评估通过） */
        private Boolean crossBorder;
    }
}
