package com.company.sdp.module.m2source.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.m2source.application.CollectionServiceCatalog;
import com.company.sdp.module.m2source.application.SourceAppService;
import com.company.sdp.module.m2source.dto.SourceDTO;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m2source.entity.SourceHealthProbe;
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
@RequestMapping("/api/v1/sources")
@RequiredArgsConstructor
public class SourceController {

    private final SourceAppService sourceAppService;
    private final CollectionServiceCatalog collectionServiceCatalog;

    @GetMapping
    @PreAuthorize("hasAuthority('source:view')")
    public R<PageResult<DataSourceEntity>> page(@RequestParam(defaultValue = "1") long page,
                                                @RequestParam(defaultValue = "20") long pageSize,
                                                @RequestParam(required = false) String keyword,
                                                @RequestParam(required = false) String sourceType) {
        return R.ok(sourceAppService.page(page, Math.min(pageSize, 200), keyword, sourceType));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('source:view')")
    public R<DataSourceEntity> get(@PathVariable String id) {
        return R.ok(sourceAppService.get(id));
    }

    @GetMapping("/{id}/probes")
    @PreAuthorize("hasAuthority('source:view')")
    public R<List<SourceHealthProbe>> probes(@PathVariable String id) {
        return R.ok(sourceAppService.probes(id));
    }

    /** 迭代五 M4.5：数据源类型契约 + 当前默认采集参数/凭证摘要（驱动前端表单与 AI）。 */
    @GetMapping("/{id}/schema")
    @PreAuthorize("hasAuthority('source:view')")
    public R<Map<String, Object>> schema(@PathVariable String id) {
        return R.ok(sourceAppService.schema(id));
    }

    /** 数据服务（SERVICE）：返回已开发采集服务的平台/接口目录，供前端配置选择。 */
    @GetMapping("/service-catalog")
    @PreAuthorize("hasAuthority('source:view')")
    public R<Map<String, Object>> serviceCatalog() {
        return R.ok(collectionServiceCatalog.catalog());
    }

    @PostMapping
    @PreAuthorize("hasAuthority('source:manage')")
    public R<DataSourceEntity> create(@Valid @RequestBody SourceDTO dto) {
        return R.ok(sourceAppService.create(dto));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('source:manage')")
    public R<DataSourceEntity> update(@PathVariable String id, @Valid @RequestBody SourceDTO dto) {
        return R.ok(sourceAppService.update(id, dto));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('source:manage')")
    public R<Void> delete(@PathVariable String id) {
        sourceAppService.delete(id);
        return R.ok();
    }

    /** 连通性测试：可选 body 为绑定参数（含 variables），区分连接探测与带参试运行。 */
    @PostMapping("/{id}/test")
    @PreAuthorize("hasAuthority('source:manage')")
    public R<Map<String, Object>> test(@PathVariable String id,
                                       @RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> binding = body;
        if (body != null && body.get("bindingParams") instanceof Map<?, ?> nested) {
            Map<String, Object> converted = new java.util.LinkedHashMap<>();
            nested.forEach((k, v) -> converted.put(String.valueOf(k), v));
            binding = converted;
        }
        return R.ok(sourceAppService.test(id, binding));
    }

    /** FR-08 Robots 遵从：校验网页类数据源的 robots.txt 并留存校验结果。 */
    @PostMapping("/{id}/robots-check")
    @PreAuthorize("hasAuthority('source:manage')")
    public R<Map<String, Object>> robotsCheck(@PathVariable String id) {
        return R.ok(sourceAppService.checkRobots(id));
    }
}
