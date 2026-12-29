package com.company.sdp.module.m1demand.controller;

import com.company.sdp.common.PageResult;
import com.company.sdp.common.R;
import com.company.sdp.module.m1demand.application.AttachmentAppService;
import com.company.sdp.module.m1demand.application.DemandAppService;
import com.company.sdp.module.m1demand.dto.DemandChangeDTO;
import com.company.sdp.module.m1demand.dto.DemandDTO;
import com.company.sdp.module.m1demand.dto.DemandSourceDTO;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.entity.FieldMapping;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/demands")
@RequiredArgsConstructor
public class DemandController {

    private final DemandAppService demandAppService;
    private final AttachmentAppService attachmentAppService;

    @GetMapping
    @PreAuthorize("hasAuthority('demand:view')")
    public R<PageResult<CollectDemand>> page(@RequestParam(defaultValue = "1") long page,
                                             @RequestParam(defaultValue = "20") long pageSize,
                                             @RequestParam(required = false) String status,
                                             @RequestParam(required = false) String keyword,
                                             @RequestParam(defaultValue = "false") boolean mine) {
        return R.ok(demandAppService.page(page, Math.min(pageSize, 200), status, keyword, mine));
    }

    @GetMapping("/effective")
    @PreAuthorize("hasAuthority('demand:view')")
    public R<List<CollectDemand>> effective() {
        return R.ok(demandAppService.effectiveList());
    }

    /** 建任务候选：仅「采集中」（已关联数据源、未关联任务）需求。 */
    @GetMapping("/job-candidates")
    @PreAuthorize("hasAuthority('demand:view')")
    public R<List<CollectDemand>> jobCandidates() {
        return R.ok(demandAppService.jobCandidates());
    }

    @GetMapping("/statuses")
    @PreAuthorize("hasAuthority('demand:view')")
    public R<List<String>> statuses() {
        return R.ok(List.copyOf(demandAppService.statuses()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('demand:view')")
    public R<Map<String, Object>> detail(@PathVariable String id) {
        return R.ok(demandAppService.detail(id));
    }

    @GetMapping("/{id}/mappings")
    @PreAuthorize("hasAuthority('demand:view')")
    public R<List<FieldMapping>> mappings(@PathVariable String id) {
        return R.ok(demandAppService.mappings(id));
    }

    @PutMapping("/{id}/mappings")
    @PreAuthorize("hasAuthority('demand:edit')")
    public R<CollectDemand> updateMappings(@PathVariable String id,
                                           @RequestBody List<DemandDTO.FieldItem> fields) {
        return R.ok(demandAppService.updateMappings(id, fields));
    }

    /** 技术映射补全：审核通过后由执行者补全源字段/结果表 key/转换规则等，不重新审核。 */
    @PutMapping("/{id}/technical-mappings")
    @PreAuthorize("hasAuthority('demand:mapping_edit')")
    public R<CollectDemand> updateTechnicalMappings(@PathVariable String id,
                                                    @RequestBody List<DemandDTO.FieldItem> fields) {
        return R.ok(demandAppService.updateTechnicalMappings(id, fields));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('demand:create')")
    public R<CollectDemand> create(@Valid @RequestBody DemandDTO dto) {
        return R.ok(demandAppService.create(dto));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('demand:edit')")
    public R<CollectDemand> update(@PathVariable String id, @Valid @RequestBody DemandDTO dto) {
        return R.ok(demandAppService.update(id, dto));
    }

    /** 关联数据源：开发中需求选择已有数据源建立关联，关联后进入采集中。 */
    @PostMapping("/{id}/source")
    @PreAuthorize("hasAuthority('source:manage')")
    public R<CollectDemand> bindSource(@PathVariable String id, @Valid @RequestBody BindSourceDTO dto) {
        return R.ok(demandAppService.bindSource(id, dto.getSourceId()));
    }

    // ---------------- 需求多数据源绑定（M4.5 批次二） ----------------

    @GetMapping("/{id}/source-bindings")
    @PreAuthorize("hasAuthority('demand:view')")
    public R<List<Map<String, Object>>> sourceBindings(@PathVariable String id) {
        return R.ok(demandAppService.sourceBindings(id));
    }

    @PostMapping("/{id}/source-bindings")
    @PreAuthorize("hasAuthority('source:manage')")
    public R<Map<String, Object>> addBinding(@PathVariable String id,
                                             @Valid @RequestBody DemandSourceDTO dto) {
        return R.ok(demandAppService.addBinding(id, dto));
    }

    @PutMapping("/{id}/source-bindings/{bindingId}")
    @PreAuthorize("hasAuthority('source:manage')")
    public R<Map<String, Object>> updateBinding(@PathVariable String id,
                                                @PathVariable String bindingId,
                                                @RequestBody DemandSourceDTO dto) {
        return R.ok(demandAppService.updateBinding(id, bindingId, dto));
    }

    @DeleteMapping("/{id}/source-bindings/{bindingId}")
    @PreAuthorize("hasAuthority('source:manage')")
    public R<Void> deleteBinding(@PathVariable String id, @PathVariable String bindingId) {
        demandAppService.deleteBinding(id, bindingId);
        return R.ok();
    }

    /** 变更：已关联数据源/任务的需求更换数据源或任务，不重新审核。 */
    @PostMapping("/{id}/change")
    @PreAuthorize("hasAuthority('demand:change')")
    public R<CollectDemand> change(@PathVariable String id, @Valid @RequestBody DemandChangeDTO dto) {
        return R.ok(demandAppService.change(id, dto));
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize("hasAuthority('demand:audit')")
    public R<CollectDemand> approve(@PathVariable String id, @RequestBody(required = false) AuditDTO dto) {
        AuditDTO body = dto == null ? new AuditDTO() : dto;
        return R.ok(demandAppService.approve(id, body.getOpinion(), body.isHighRiskConfirm()));
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAuthority('demand:audit')")
    public R<CollectDemand> reject(@PathVariable String id, @RequestBody AuditDTO dto) {
        return R.ok(demandAppService.reject(id, dto.getOpinion()));
    }

    @PostMapping("/{id}/archive")
    @PreAuthorize("hasAuthority('demand:archive')")
    public R<CollectDemand> archive(@PathVariable String id) {
        return R.ok(demandAppService.archive(id));
    }

    /** 采集中/已完成需求：针对某张结果表提交新增字段申请（需审核）。 */
    @PostMapping("/{id}/field-additions")
    @PreAuthorize("hasAuthority('demand:field_add')")
    public R<Map<String, Object>> submitFieldAdd(@PathVariable String id,
                                                 @Valid @RequestBody FieldAddDTO dto) {
        return R.ok(demandAppService.submitFieldAdd(id, dto.getTableKey(), dto.getFields()));
    }

    @GetMapping("/{id}/field-additions")
    @PreAuthorize("hasAuthority('demand:view')")
    public R<List<Map<String, Object>>> fieldAdditions(@PathVariable String id) {
        demandAppService.require(id);
        return R.ok(demandAppService.listFieldAdds(id));
    }

    // ---------------- 需求附件 ----------------

    /** 登记页草稿态附件（需求尚未创建时以 draftKey 定位）。 */
    @GetMapping("/attachments/draft")
    @PreAuthorize("hasAuthority('demand:view')")
    public R<List<Map<String, Object>>> draftAttachments(@RequestParam String draftKey) {
        return R.ok(attachmentAppService.listByDraft(draftKey));
    }

    @GetMapping("/{id}/attachments")
    @PreAuthorize("hasAuthority('demand:view')")
    public R<List<Map<String, Object>>> attachments(@PathVariable String id) {
        demandAppService.require(id);
        return R.ok(attachmentAppService.listByDemand(id));
    }

    @PostMapping("/attachments")
    @PreAuthorize("hasAnyAuthority('demand:create','demand:edit')")
    public R<Map<String, Object>> uploadAttachment(@RequestParam("file") MultipartFile file,
                                                   @RequestParam(required = false) String demandId,
                                                   @RequestParam(required = false) String draftKey) {
        return R.ok(attachmentAppService.upload(file, demandId, draftKey));
    }

    @GetMapping("/attachments/{attachmentId}/url")
    @PreAuthorize("hasAuthority('demand:view')")
    public R<Map<String, Object>> attachmentUrl(@PathVariable String attachmentId) {
        return R.ok(attachmentAppService.downloadUrl(attachmentId));
    }

    /** 富文本内嵌图片上传：返回带签名的相对地址，直接插入正文 img。 */
    @PostMapping("/attachments/image")
    @PreAuthorize("hasAnyAuthority('demand:create','demand:edit')")
    public R<Map<String, Object>> uploadImage(@RequestParam("file") MultipartFile file,
                                              @RequestParam(required = false) String demandId,
                                              @RequestParam(required = false) String draftKey) {
        return R.ok(attachmentAppService.uploadImage(file, demandId, draftKey));
    }

    @DeleteMapping("/attachments/{attachmentId}")
    @PreAuthorize("hasAnyAuthority('demand:create','demand:edit')")
    public R<Void> deleteAttachment(@PathVariable String attachmentId) {
        attachmentAppService.delete(attachmentId);
        return R.ok();
    }

    @Data
    public static class BindSourceDTO {
        @NotBlank(message = "请选择要关联的数据源")
        private String sourceId;
    }

    @Data
    public static class AuditDTO {
        private String opinion;
        private boolean highRiskConfirm = false;
    }

    @Data
    public static class MappingDTO {
        @NotBlank
        private String resultField;
        @NotBlank
        private String sourceField;
    }

    @Data
    public static class FieldAddDTO {
        /** 结果子表键（空=默认表） */
        private String tableKey;
        @Valid
        @NotEmpty(message = "请至少添加 1 个新增字段")
        private List<DemandDTO.FieldItem> fields = new ArrayList<>();
    }
}
