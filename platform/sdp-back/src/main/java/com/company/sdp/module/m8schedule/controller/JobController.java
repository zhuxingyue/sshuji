package com.company.sdp.module.m8schedule.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.m8schedule.application.JobAppService;
import com.company.sdp.module.m8schedule.dto.JobDTO;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import jakarta.validation.Valid;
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

@RestController
@RequestMapping("/api/v1/jobs")
@RequiredArgsConstructor
public class JobController {

    private final JobAppService jobAppService;

    @GetMapping
    @PreAuthorize("hasAuthority('job:view')")
    public R<PageResult<CollectJob>> page(@RequestParam(defaultValue = "1") long page,
                                          @RequestParam(defaultValue = "20") long pageSize,
                                          @RequestParam(required = false) String demandId,
                                          @RequestParam(required = false) String status,
                                          @RequestParam(required = false) String keyword) {
        return R.ok(jobAppService.page(page, Math.min(pageSize, 200), demandId, status, keyword));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('job:view')")
    public R<Map<String, Object>> detail(@PathVariable String id) {
        return R.ok(jobAppService.detail(id));
    }

    /** 迭代二：DAG 依赖图。 */
    @GetMapping("/dag")
    @PreAuthorize("hasAuthority('job:view')")
    public R<Map<String, Object>> dag() {
        return R.ok(jobAppService.dag());
    }

    /** 迭代二：可视化编排保存依赖连线。 */
    @PutMapping("/{id}/dependencies")
    @PreAuthorize("hasAuthority('job:config')")
    public R<CollectJob> updateDependencies(@PathVariable String id, @RequestBody DependencyDTO dto) {
        return R.ok(jobAppService.updateDependencies(id, dto.getDependsOn()));
    }

    /** 迭代二：调度甘特时间轴与冲突检测。 */
    @GetMapping("/timeline")
    @PreAuthorize("hasAuthority('job:view')")
    public R<Map<String, Object>> timeline(@RequestParam(defaultValue = "12") int hours) {
        return R.ok(jobAppService.timeline(hours));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('job:config')")
    public R<CollectJob> create(@Valid @RequestBody JobDTO dto) {
        return R.ok(jobAppService.create(dto));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('job:config')")
    public R<CollectJob> update(@PathVariable String id, @Valid @RequestBody JobDTO dto) {
        return R.ok(jobAppService.update(id, dto));
    }

    @PostMapping("/{id}/toggle")
    @PreAuthorize("hasAuthority('job:config')")
    public R<CollectJob> toggle(@PathVariable String id, @RequestParam boolean enabled) {
        return R.ok(jobAppService.toggle(id, enabled));
    }

    @PostMapping("/{id}/run")
    @PreAuthorize("hasAuthority('job:run')")
    public R<Map<String, Object>> run(@PathVariable String id) {
        return R.ok(jobAppService.run(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('job:config')")
    public R<Void> delete(@PathVariable String id) {
        jobAppService.delete(id);
        return R.ok();
    }

    @GetMapping("/{id}/logs")
    @PreAuthorize("hasAuthority('job:view')")
    public R<PageResult<Map<String, Object>>> logs(@PathVariable String id,
                                                   @RequestParam(defaultValue = "1") long page,
                                                   @RequestParam(defaultValue = "20") long pageSize) {
        return R.ok(jobAppService.logs(id, page, Math.min(pageSize, 200)));
    }

    @lombok.Data
    public static class DependencyDTO {
        private List<String> dependsOn;
    }
}
