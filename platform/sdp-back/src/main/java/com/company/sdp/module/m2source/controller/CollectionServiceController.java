package com.company.sdp.module.m2source.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.m2source.application.CollectionServiceCatalogService;
import com.company.sdp.module.m2source.application.CollectionServiceNodeService;
import com.company.sdp.module.m2source.dto.CollectionServiceActionDTO;
import com.company.sdp.module.m2source.dto.CollectionServiceDTO;
import com.company.sdp.module.m2source.dto.CollectionServiceNodeDTO;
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

/**
 * 数据服务（采集服务）可配置目录管理：/api/v1/collection-services。
 * 查看权限所有角色只读，维护权限仅管理员（collection-service:manage）。
 */
@RestController
@RequestMapping("/api/v1/collection-services")
@RequiredArgsConstructor
public class CollectionServiceController {

    private final CollectionServiceCatalogService catalogService;
    private final CollectionServiceNodeService nodeService;

    @GetMapping
    @PreAuthorize("hasAuthority('collection-service:view')")
    public R<PageResult<Map<String, Object>>> page(@RequestParam(defaultValue = "1") long page,
                                                   @RequestParam(defaultValue = "20") long pageSize,
                                                   @RequestParam(required = false) String keyword,
                                                   @RequestParam(required = false) String status) {
        return R.ok(catalogService.page(page, Math.min(pageSize, 200), keyword, status));
    }

    @GetMapping("/catalog")
    @PreAuthorize("hasAnyAuthority('collection-service:view', 'source:view')")
    public R<Map<String, Object>> catalog() {
        return R.ok(catalogService.catalog());
    }

    @GetMapping("/{serviceId}")
    @PreAuthorize("hasAuthority('collection-service:view')")
    public R<Map<String, Object>> detail(@PathVariable String serviceId) {
        return R.ok(catalogService.detail(serviceId));
    }

    @GetMapping("/nodes")
    @PreAuthorize("hasAuthority('collection-service:view')")
    public R<List<Map<String, Object>>> nodes() {
        return R.ok(nodeService.listNodes());
    }

    @PostMapping("/nodes")
    @PreAuthorize("hasAuthority('collection-service:manage')")
    public R<Map<String, Object>> createNode(@Valid @RequestBody CollectionServiceNodeDTO dto) {
        return R.ok(nodeService.createNode(dto));
    }

    @PostMapping("/nodes/probe-all")
    @PreAuthorize("hasAuthority('collection-service:manage')")
    public R<List<Map<String, Object>>> probeAllNodes() {
        return R.ok(nodeService.probeAll());
    }

    @PostMapping("/nodes/{nodeId}/probe")
    @PreAuthorize("hasAuthority('collection-service:manage')")
    public R<Map<String, Object>> probeNode(@PathVariable String nodeId) {
        return R.ok(nodeService.probeNode(nodeId));
    }

    @PutMapping("/nodes/{nodeId}")
    @PreAuthorize("hasAuthority('collection-service:manage')")
    public R<Map<String, Object>> updateNode(@PathVariable String nodeId,
                                             @Valid @RequestBody CollectionServiceNodeDTO dto) {
        return R.ok(nodeService.updateNode(nodeId, dto));
    }

    @DeleteMapping("/nodes/{nodeId}")
    @PreAuthorize("hasAuthority('collection-service:manage')")
    public R<Void> deleteNode(@PathVariable String nodeId) {
        nodeService.deleteNode(nodeId);
        return R.ok();
    }

    @PostMapping
    @PreAuthorize("hasAuthority('collection-service:manage')")
    public R<Map<String, Object>> create(@Valid @RequestBody CollectionServiceDTO dto) {
        return R.ok(catalogService.createService(dto));
    }

    @PutMapping("/{serviceId}")
    @PreAuthorize("hasAuthority('collection-service:manage')")
    public R<Map<String, Object>> update(@PathVariable String serviceId, @Valid @RequestBody CollectionServiceDTO dto) {
        return R.ok(catalogService.updateService(serviceId, dto));
    }

    @DeleteMapping("/{serviceId}")
    @PreAuthorize("hasAuthority('collection-service:manage')")
    public R<Void> delete(@PathVariable String serviceId) {
        catalogService.deleteService(serviceId);
        return R.ok();
    }

    @PostMapping("/{serviceId}/actions")
    @PreAuthorize("hasAuthority('collection-service:manage')")
    public R<Map<String, Object>> createAction(@PathVariable String serviceId,
                                               @Valid @RequestBody CollectionServiceActionDTO dto) {
        return R.ok(catalogService.createAction(serviceId, dto));
    }

    @PutMapping("/{serviceId}/actions/{actionId}")
    @PreAuthorize("hasAuthority('collection-service:manage')")
    public R<Map<String, Object>> updateAction(@PathVariable String serviceId,
                                               @PathVariable String actionId,
                                               @Valid @RequestBody CollectionServiceActionDTO dto) {
        return R.ok(catalogService.updateAction(serviceId, actionId, dto));
    }

    @DeleteMapping("/{serviceId}/actions/{actionId}")
    @PreAuthorize("hasAuthority('collection-service:manage')")
    public R<Void> deleteAction(@PathVariable String serviceId, @PathVariable String actionId) {
        catalogService.deleteAction(serviceId, actionId);
        return R.ok();
    }
}
