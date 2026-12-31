package com.company.sdp.module.m1demand.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.company.sdp.common.BizException;
import com.company.sdp.common.HtmlSanitizer;
import com.company.sdp.common.Ids;
import com.company.sdp.common.PageResult;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.compliance.application.UsagePolicyService;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m1demand.domain.DemandStateMachine;
import com.company.sdp.module.m1demand.dto.DemandChangeDTO;
import com.company.sdp.module.m1demand.dto.DemandDTO;
import com.company.sdp.module.m1demand.dto.DemandSourceDTO;
import com.company.sdp.module.m1demand.entity.CollectDemand;
import com.company.sdp.module.m1demand.entity.DemandFieldAdd;
import com.company.sdp.module.m1demand.entity.DemandHistory;
import com.company.sdp.module.m1demand.entity.DemandSource;
import com.company.sdp.module.m1demand.entity.FieldMapping;
import com.company.sdp.module.m1demand.mapper.DemandFieldAddMapper;
import com.company.sdp.module.m1demand.mapper.DemandHistoryMapper;
import com.company.sdp.module.m1demand.mapper.DemandMapper;
import com.company.sdp.module.m1demand.mapper.DemandSourceMapper;
import com.company.sdp.module.m1demand.mapper.FieldMappingMapper;
import com.company.sdp.module.m2source.api.SourceApi;
import com.company.sdp.module.m3auth.application.AuthAppService;
import com.company.sdp.module.m3auth.entity.ApprovalRecord;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import com.company.sdp.module.m8schedule.entity.CollectJob;
import com.company.sdp.module.m8schedule.entity.WatermarkStore;
import com.company.sdp.module.m8schedule.mapper.JobMapper;
import com.company.sdp.module.m8schedule.mapper.WatermarkMapper;
import com.company.sdp.module.result.application.ResultTableService;
import com.company.sdp.module.result.entity.ResultTableMeta;
import com.company.sdp.security.SecurityUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * M1：需求登记 / 状态流转 / 版本 / 字段映射。
 * 关联数据源前校验数据源已登记且启用，否则 40301。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DemandAppService {

    private final DemandMapper demandMapper;
    private final FieldMappingMapper mappingMapper;
    private final DemandSourceMapper demandSourceMapper;
    private final DemandFieldAddMapper fieldAddMapper;
    private final DemandHistoryMapper historyMapper;
    private final SourceApi sourceApi;
    private final AuthAppService authAppService;
    private final ResultTableService resultTableService;
    private final AuditService auditService;
    private final AttachmentAppService attachmentAppService;
    private final JobMapper jobMapper;
    private final WatermarkMapper watermarkMapper;
    private final UserMapper userMapper;
    private final UsagePolicyService usagePolicyService;
    private final ObjectMapper objectMapper;

    public PageResult<CollectDemand> page(long page, long pageSize, String status, String keyword, boolean mine) {
        LambdaQueryWrapper<CollectDemand> q = new LambdaQueryWrapper<CollectDemand>()
                .eq(StringUtils.hasText(status), CollectDemand::getStatus, status)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(CollectDemand::getDemandName, keyword)
                        .or().like(CollectDemand::getDemandId, keyword));
        if (mine) {
            q.eq(CollectDemand::getOwnerId, SecurityUtils.userId());
        }
        q.orderByDesc(CollectDemand::getCreateTime);
        PageResult<CollectDemand> result = PageResult.of(demandMapper.selectPage(new Page<>(page, pageSize), q));
        fillJobCount(result.getList());
        fillOwnerNames(result.getList());
        fillMappingStatus(result.getList());
        return result;
    }

    /** 列表展示：填充技术映射完整度，用于建任务入口提示与禁用。 */
    private void fillMappingStatus(List<CollectDemand> demands) {
        if (demands == null || demands.isEmpty()) {
            return;
        }
        for (CollectDemand d : demands) {
            List<FieldMapping> list = mappings(d.getDemandId());
            List<String> missing = missingSourceFields(list);
            d.setMappingComplete(!list.isEmpty() && missing.isEmpty());
            d.setMissingMappingCount(missing.size());
        }
    }

    /** 列表/详情展示：按 ownerId 填充创建人姓名（无对应用户时回退 ownerId）。 */
    private void fillOwnerNames(List<CollectDemand> demands) {
        if (demands == null || demands.isEmpty()) {
            return;
        }
        Set<String> ids = demands.stream().map(CollectDemand::getOwnerId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Map<String, String> names = new LinkedHashMap<>();
        for (SysUser u : userMapper.selectBatchIds(ids)) {
            names.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername());
        }
        for (CollectDemand d : demands) {
            d.setOwnerName(names.getOrDefault(d.getOwnerId(), d.getOwnerId()));
        }
    }

    /** 列表页展示用：统计每个需求已创建的采集任务数（决定是否显示「查看任务」）。 */
    private void fillJobCount(List<CollectDemand> demands) {
        if (demands == null || demands.isEmpty()) {
            return;
        }
        List<String> ids = demands.stream().map(CollectDemand::getDemandId).toList();
        Map<String, Long> counts = jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                        .select(CollectJob::getDemandId)
                        .in(CollectJob::getDemandId, ids))
                .stream()
                .collect(Collectors.groupingBy(CollectJob::getDemandId, Collectors.counting()));
        for (CollectDemand d : demands) {
            d.setJobCount(counts.getOrDefault(d.getDemandId(), 0L).intValue());
        }
    }

    public List<CollectDemand> effectiveList() {
        return demandMapper.selectList(new LambdaQueryWrapper<CollectDemand>()
                .in(CollectDemand::getStatus, List.of(DemandStateMachine.DEVELOPING, DemandStateMachine.COLLECTING,
                        DemandStateMachine.DONE))
                .orderByDesc(CollectDemand::getCreateTime)
                .last("limit 200"));
    }

    /** 建任务候选：已审核通过且仍有未建任务的启用数据源绑定（含多源剩余绑定）。 */
    public List<CollectDemand> jobCandidates() {
        List<CollectDemand> list = demandMapper.selectList(new LambdaQueryWrapper<CollectDemand>()
                .in(CollectDemand::getStatus, List.of(DemandStateMachine.COLLECTING, DemandStateMachine.DONE))
                .orderByDesc(CollectDemand::getCreateTime)
                .last("limit 200"));
        List<CollectDemand> candidates = new ArrayList<>();
        for (CollectDemand d : list) {
            List<DemandSource> bindings = bindings(d.getDemandId());
            boolean hasOpen;
            if (bindings.isEmpty()) {
                hasOpen = StringUtils.hasText(d.getSourceId()) && !hasJob(d);
            } else {
                hasOpen = bindings.stream().anyMatch(b -> "启用".equals(b.getStatus())
                        && bindingJobCount(b.getDemandSourceId()) == 0);
            }
            if (hasOpen) {
                candidates.add(d);
            }
        }
        fillMappingStatus(candidates);
        return candidates;
    }

    public CollectDemand require(String id) {
        CollectDemand demand = demandMapper.selectById(id);
        if (demand == null) {
            throw BizException.notFound("需求不存在：" + id);
        }
        return demand;
    }

    public Map<String, Object> detail(String id) {
        CollectDemand demand = require(id);
        fillOwnerNames(List.of(demand));
        List<FieldMapping> allMappings = mappings(id);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("demand", demand);
        vo.put("fieldList", readJson(demand.getFieldList(), List.class, List.of()));
        vo.put("mappings", allMappings);
        vo.put("approvals", fillApproverNames(authAppService.records("DEMAND", id)));
        vo.put("attachments", attachmentAppService.listByDemand(id));
        vo.put("descText", HtmlSanitizer.toPlainText(demand.getDescHtml()));
        List<DemandHistory> histories = historyMapper.selectList(new LambdaQueryWrapper<DemandHistory>()
                .eq(DemandHistory::getDemandId, id)
                .orderByDesc(DemandHistory::getVersion)
                .orderByDesc(DemandHistory::getHistoryId));
        fillHistoryDetails(histories);
        vo.put("history", histories);
        vo.put("actions", DemandStateMachine.actionsOf(demand.getStatus()));
        // 需求 ↔ 结果表 1:N：字段映射涉及的结果表 + 已建表元数据合并输出
        List<ResultTableMeta> metas = resultTableService.listByDemand(id);
        List<String> missingFields = missingSourceFields(allMappings);
        vo.put("mappingComplete", !allMappings.isEmpty() && missingFields.isEmpty());
        vo.put("missingSourceFields", missingFields);
        vo.put("resultLocked", hasResultData(metas));
        Map<String, ResultTableMeta> metaByKey = new LinkedHashMap<>();
        for (ResultTableMeta meta : metas) {
            metaByKey.put(ResultTableService.normalizeTableKey(meta.getTableKey()), meta);
        }
        Map<String, Map<String, Object>> tables = new LinkedHashMap<>();
        for (FieldMapping fm : allMappings) {
            String key = DemandApi.normalizeTableKey(fm.getTableKey());
            tables.computeIfAbsent(key, k -> resultTableVo(demand, k, metaByKey.get(k)));
        }
        for (ResultTableMeta meta : metas) {
            String key = ResultTableService.normalizeTableKey(meta.getTableKey());
            tables.computeIfAbsent(key, k -> resultTableVo(demand, k, meta));
        }
        if (tables.isEmpty()) {
            tables.put("", resultTableVo(demand, "", null));
        }
        vo.put("resultTables", new ArrayList<>(tables.values()));
        // 兼容旧前端：默认表存在则取默认表，否则取第一张子表
        vo.put("resultTable", tables.containsKey("") ? tables.get("") : tables.values().iterator().next());
        DemandFieldAdd pendingAdd = pendingFieldAdd(id);
        vo.put("pendingFieldAdd", pendingAdd == null ? null : fieldAddVo(pendingAdd));
        vo.put("fieldAdditions", listFieldAdds(id));
        List<Map<String, Object>> sourceBindings = sourceBindings(id);
        vo.put("sourceBindings", sourceBindings);
        vo.put("bindingCount", sourceBindings.size());
        vo.put("jobs", demandJobs(id));
        return vo;
    }

    private Map<String, Object> resultTableVo(CollectDemand demand, String tableKey, ResultTableMeta meta) {
        String key = ResultTableService.normalizeTableKey(tableKey);
        Map<String, Object> tableVo = new LinkedHashMap<>();
        tableVo.put("tableKey", key);
        tableVo.put("sourceTable", meta != null ? meta.getSourceTable() : (key.isEmpty() ? null : key));
        tableVo.put("tableName", meta != null ? meta.getTableName()
                : ResultTableService.tableNameOf(demand.getDemandId(), key));
        tableVo.put("displayName", meta != null ? meta.getDisplayName()
                : ResultTableService.displayNameOf(demand.getResultTableName(), demand.getDemandName(), key));
        tableVo.put("built", meta != null);
        tableVo.put("rowCount", meta == null ? 0L : meta.getRowCount());
        tableVo.put("lastCollectTime", meta == null ? null : meta.getLastCollectTime());
        return tableVo;
    }

    public List<FieldMapping> mappings(String demandId) {
        CollectDemand demand = require(demandId);
        return mappingMapper.selectList(new LambdaQueryWrapper<FieldMapping>()
                .eq(FieldMapping::getDemandId, demandId)
                .eq(FieldMapping::getVersion, demand.getVersion())
                .orderByAsc(FieldMapping::getCreateTime));
    }

    /** 指定结果表的字段映射：精确匹配优先，子表未配置时回退默认表映射。 */
    public List<FieldMapping> mappings(String demandId, String tableKey) {
        CollectDemand demand = require(demandId);
        String key = DemandApi.normalizeTableKey(tableKey);
        List<FieldMapping> list = mappingMapper.selectList(new LambdaQueryWrapper<FieldMapping>()
                .eq(FieldMapping::getDemandId, demandId)
                .eq(FieldMapping::getVersion, demand.getVersion())
                .eq(FieldMapping::getTableKey, key)
                .orderByAsc(FieldMapping::getCreateTime));
        if (list.isEmpty() && !key.isEmpty()) {
            list = mappingMapper.selectList(new LambdaQueryWrapper<FieldMapping>()
                    .eq(FieldMapping::getDemandId, demandId)
                    .eq(FieldMapping::getVersion, demand.getVersion())
                    .eq(FieldMapping::getTableKey, "")
                    .orderByAsc(FieldMapping::getCreateTime));
        }
        return list;
    }

    /** 当前版本的字段映射快照（供结果表建表/补列，含全部结果表）。 */
    public List<DemandApi.Mapping> mappingSnapshot(String demandId) {
        CollectDemand demand = require(demandId);
        return mappingsOf(demandId, demand.getVersion());
    }

    /** 指定结果表的字段映射快照。 */
    public List<DemandApi.Mapping> mappingSnapshot(String demandId, String tableKey) {
        return DemandApi.forTable(mappingSnapshot(demandId), tableKey);
    }

    /** 供建表使用的映射快照（指定版本）。 */
    private List<DemandApi.Mapping> mappingsOf(String demandId, int version) {
        return mappingMapper.selectList(new LambdaQueryWrapper<FieldMapping>()
                        .eq(FieldMapping::getDemandId, demandId)
                        .eq(FieldMapping::getVersion, version)
                        .orderByAsc(FieldMapping::getCreateTime))
                .stream()
                .map(m -> new DemandApi.Mapping(m.getResultField(), m.getSourceField(), m.getDataType(),
                        m.getTransformRule(), m.getValidateRule(), m.getDefaultValue(),
                        m.getIsRequired() != null && m.getIsRequired() == 1, m.getTableKey(), m.getBizMeaning()))
                .toList();
    }

    @Transactional
    public CollectDemand create(DemandDTO dto) {
        CollectDemand demand = new CollectDemand();
        demand.setDemandId(Ids.demandId());
        demand.setDemandName(dto.getDemandName());
        // 业务主线：登记阶段不关联数据源，审核通过后通过「关联数据源」建立关联
        demand.setSourceId(null);
        demand.setSourceType(null);
        demand.setSourceConfig(writeJson(Map.of()));
        demand.setResultTableName(dto.getResultTableName());
        normalizeFieldItems(dto.getFieldList());
        demand.setFieldList(writeJson(dto.getFieldList()));
        demand.setPriority(dto.getPriority() == null ? 3 : dto.getPriority());
        demand.setOwnerId(SecurityUtils.userId());
        demand.setAuthBasis(dto.getAuthBasis());
        applyUsagePolicy(demand, dto);
        demand.setCrossBorderStatus("未评估");
        demand.setRemark(remarkOf(dto.getRemark(), dto.getDescHtml()));
        demand.setDescHtml(HtmlSanitizer.clean(dto.getDescHtml()));
        demand.setVersion(1);
        demand.setStatus(DemandStateMachine.PENDING);
        demandMapper.insert(demand);
        saveMappings(demand.getDemandId(), demand.getVersion(), dto.getFieldList());
        attachmentAppService.bind(demand.getDemandId(), dto.getAttachmentIds(), dto.getDraftKey());
        saveHistory(demand, "需求登记", null, "登记需求：" + demand.getDemandName());
        auditService.record("demand", "submit", demand.getDemandId(),
                "登记需求：" + demand.getDemandName() + "，授权依据：" + demand.getAuthBasis()
                        + describeUsage(demand));
        return demand;
    }

    @Transactional
    public CollectDemand update(String id, DemandDTO dto) {
        CollectDemand demand = require(id);
        SecurityUtils.assertOwnerOrAdmin(demand.getOwnerId(), "仅可编辑本人创建的需求");
        // 编辑：待审核 / 已驳回 / 审核通过未关联数据源（开发中）可改，保存后重新进入待审核
        if (!List.of(DemandStateMachine.PENDING, DemandStateMachine.REJECTED, DemandStateMachine.DEVELOPING)
                .contains(demand.getStatus())) {
            throw BizException.conflict("当前状态 " + demand.getStatus() + " 不允许编辑，请使用「变更」");
        }
        assertNoPendingFieldAdd(id);
        // 数据源/任务关联通过「变更」维护，编辑不改动关联关系
        demand.setDemandName(dto.getDemandName());
        demand.setSourceConfig(writeJson(dto.getSourceConfig() == null ? Map.of() : dto.getSourceConfig()));
        demand.setResultTableName(dto.getResultTableName());
        normalizeFieldItems(dto.getFieldList());
        demand.setFieldList(writeJson(dto.getFieldList()));
        demand.setPriority(dto.getPriority() == null ? 3 : dto.getPriority());
        demand.setAuthBasis(dto.getAuthBasis());
        applyUsagePolicy(demand, dto);
        demand.setRemark(remarkOf(dto.getRemark(), dto.getDescHtml()));
        demand.setDescHtml(HtmlSanitizer.clean(dto.getDescHtml()));
        demand.setVersion(demand.getVersion() + 1);
        String fromStatus = demand.getStatus();
        demand.setStatus(DemandStateMachine.next(demand.getStatus(), DemandStateMachine.SUBMIT));
        demandMapper.updateById(demand);
        // 显式 set：允许清空用途限制（updateById 会忽略 null）
        demandMapper.update(null, new LambdaUpdateWrapper<CollectDemand>()
                .eq(CollectDemand::getDemandId, id)
                .set(CollectDemand::getUsageLimit, demand.getUsageLimit())
                .set(CollectDemand::getShareScope, demand.getShareScope())
                .set(CollectDemand::getCrossBorder, demand.getCrossBorder()));
        saveMappings(id, demand.getVersion(), dto.getFieldList());
        attachmentAppService.bind(id, dto.getAttachmentIds(), dto.getDraftKey());
        saveHistory(demand, "编辑提交", fromStatus, "编辑需求并提交审核，版本 " + demand.getVersion());
        auditService.record("demand", "update", id,
                "编辑需求并提交审核，版本 " + demand.getVersion() + describeUsage(demand));
        return demand;
    }
    
    /**
     * 关联数据源：审核通过（开发中）的需求选择已有数据源建立关联，关联后按「数据源 + 任务」刷新状态。
     */
    @Transactional
    public CollectDemand bindSource(String id, String sourceId) {
        CollectDemand demand = require(id);
        if (!DemandStateMachine.DEVELOPING.equals(demand.getStatus())) {
            throw BizException.conflict("仅「开发中」需求可关联数据源，当前：" + demand.getStatus());
        }
        if (StringUtils.hasText(demand.getSourceId())) {
            throw BizException.conflict("需求已关联数据源：" + demand.getSourceId());
        }
        String normalized = normalizeSourceId(sourceId);
        if (normalized == null) {
            throw BizException.badRequest("请选择要关联的数据源");
        }
        SourceApi.AuthCheck check = checkSource(normalized);
        demand.setSourceId(normalized);
        demand.setSourceType(check.sourceType());
        String fromStatus = demand.getStatus();
        demand.setStatus(DemandStateMachine.progressStatus(true, hasJob(demand)));
        demandMapper.updateById(demand);
        // 兼容旧单源入口：同步创建 source_key=default 默认绑定，使多源绑定层与存量一致
        List<DemandSource> existing = bindings(id);
        if (existing.isEmpty()) {
            Map<String, Object> config = parseConfigMap(demand.getSourceConfig());
            config.keySet().removeIf(k -> k == null || k.startsWith("__"));
            LocalDateTime now = LocalDateTime.now();
            DemandSource ds = new DemandSource();
            ds.setDemandSourceId(Ids.id("DS"));
            ds.setTenantId("default");
            ds.setDemandId(id);
            ds.setSourceId(normalized);
            ds.setSourceKey("default");
            ds.setSourceConfig(writeJson(config));
            ds.setSortNo(1);
            ds.setStatus("启用");
            ds.setCreateTime(now);
            ds.setUpdateTime(now);
            demandSourceMapper.insert(ds);
        }
        saveHistory(demand, "关联数据源", fromStatus, "关联数据源：" + normalized);
        auditService.record("demand", "bind_source", id, "关联数据源：" + normalized);
        return demand;
    }

    /**
     * 新增数据源绑定（多源）：允许已审核通过的需求新增 1..N 个数据源，校验启用/白名单/必填变量，
     * 首个绑定默认使用 source_key=default，后续未指定时自动生成 s2/s3...
     */
    @Transactional
    public Map<String, Object> addBinding(String id, DemandSourceDTO dto) {
        CollectDemand demand = require(id);
        if (!List.of(DemandStateMachine.DEVELOPING, DemandStateMachine.COLLECTING, DemandStateMachine.DONE)
                .contains(demand.getStatus())) {
            throw BizException.conflict("当前状态不允许关联数据源，当前：" + demand.getStatus());
        }
        String sourceId = normalizeSourceId(dto == null ? null : dto.getSourceId());
        if (sourceId == null) {
            throw BizException.badRequest("请选择要关联的数据源");
        }
        SourceApi.AuthCheck check = checkSource(sourceId);
        List<DemandSource> existing = bindings(id);
        String sourceKey = dto == null ? null : normalizeSourceKey(dto.getSourceKey());
        if (sourceKey == null) {
            if (existing.isEmpty()) {
                sourceKey = "default";
            } else {
                Set<String> used = existing.stream().map(DemandSource::getSourceKey).collect(Collectors.toSet());
                int seq = existing.size() + 1;
                while (used.contains("s" + seq)) {
                    seq++;
                }
                sourceKey = "s" + seq;
            }
        } else {
            validateSourceKey(sourceKey);
            String candidate = sourceKey;
            if (existing.stream().anyMatch(b -> candidate.equals(b.getSourceKey()))) {
                throw BizException.conflict("数据源标识已存在：" + sourceKey);
            }
        }
        Map<String, Object> config = new LinkedHashMap<>();
        if (dto != null && dto.getSourceConfig() != null) {
            config.putAll(dto.getSourceConfig());
        }
        if (dto != null && dto.getVariables() != null) {
            config.put("variables", new LinkedHashMap<>(dto.getVariables()));
        }
        config.keySet().removeIf(k -> k == null || k.startsWith("__"));
        sourceApi.validateBindingConfig(sourceId, config);
        int sortNo = dto != null && dto.getSortNo() != null ? dto.getSortNo()
                : existing.stream().mapToInt(b -> b.getSortNo() == null ? 0 : b.getSortNo()).max().orElse(0) + 1;
        LocalDateTime now = LocalDateTime.now();
        DemandSource ds = new DemandSource();
        ds.setDemandSourceId(Ids.id("DS"));
        ds.setTenantId("default");
        ds.setDemandId(id);
        ds.setSourceId(sourceId);
        ds.setSourceKey(sourceKey);
        ds.setSourceConfig(writeJson(config));
        ds.setSortNo(sortNo);
        ds.setStatus("启用");
        ds.setCreateTime(now);
        ds.setUpdateTime(now);
        demandSourceMapper.insert(ds);
        String fromStatus = demand.getStatus();
        syncLegacyBinding(demand);
        String remark = "绑定数据源：" + sourceKey + "（" + sourceId + "，类型 " + check.sourceType() + "）";
        saveHistory(demand, "关联数据源", fromStatus, remark);
        auditService.record("demand", "bind_source", id, remark);
        return bindingVo(ds);
    }

    /** 更新数据源绑定参数/变量（不换源；无关联任务时允许更换 sourceId，sourceKey 不可变）。 */
    @Transactional
    public Map<String, Object> updateBinding(String id, String bindingId, DemandSourceDTO dto) {
        CollectDemand demand = require(id);
        DemandSource ds = requireBinding(id, bindingId);
        if (!List.of(DemandStateMachine.DEVELOPING, DemandStateMachine.COLLECTING, DemandStateMachine.DONE)
                .contains(demand.getStatus())) {
            throw BizException.conflict("当前状态不允许调整数据源绑定，当前：" + demand.getStatus());
        }
        String oldSourceId = ds.getSourceId();
        String newSourceId = oldSourceId;
        if (dto != null && StringUtils.hasText(dto.getSourceId())
                && !dto.getSourceId().trim().equals(oldSourceId)) {
            if (bindingJobCount(bindingId) > 0) {
                throw BizException.conflict("该数据源绑定已关联任务，请先解绑后再更换数据源");
            }
            newSourceId = dto.getSourceId().trim();
            checkSource(newSourceId);
        }
        if (dto != null && StringUtils.hasText(dto.getSourceKey())
                && !dto.getSourceKey().trim().equals(ds.getSourceKey())) {
            throw BizException.badRequest("不支持修改数据源标识（sourceKey）；如需调整请解绑后重新绑定");
        }
        Map<String, Object> config = dto != null && dto.getSourceConfig() != null
                ? new LinkedHashMap<>(dto.getSourceConfig()) : parseConfigMap(ds.getSourceConfig());
        if (dto != null && dto.getVariables() != null) {
            config.put("variables", new LinkedHashMap<>(dto.getVariables()));
        }
        config.keySet().removeIf(k -> k == null || k.startsWith("__"));
        sourceApi.validateBindingConfig(newSourceId, config);
        ds.setSourceId(newSourceId);
        ds.setSourceConfig(writeJson(config));
        if (dto != null && dto.getSortNo() != null) {
            ds.setSortNo(dto.getSortNo());
        }
        if (dto != null && StringUtils.hasText(dto.getStatus())) {
            String status = dto.getStatus().trim();
            if (!List.of("启用", "停用").contains(status)) {
                throw BizException.badRequest("数据源绑定状态不合法：" + dto.getStatus());
            }
            ds.setStatus(status);
        }
        ds.setUpdateTime(LocalDateTime.now());
        demandSourceMapper.updateById(ds);
        if (!newSourceId.equals(oldSourceId)) {
            jobMapper.update(null, new LambdaUpdateWrapper<CollectJob>()
                    .eq(CollectJob::getDemandSourceId, bindingId)
                    .set(CollectJob::getSourceId, newSourceId));
        }
        String fromStatus = demand.getStatus();
        syncLegacyBinding(demand);
        String remark = "更新数据源绑定：" + ds.getSourceKey() + "（" + newSourceId + "）"
                + (newSourceId.equals(oldSourceId) ? "" : "，原数据源 " + oldSourceId);
        saveHistory(demand, "更新数据源绑定", fromStatus, remark);
        auditService.record("demand", "source_binding_update", id, remark);
        return bindingVo(ds);
    }

    /** 解绑数据源：已关联采集任务的绑定禁止解绑；解绑后按剩余绑定重新派生需求状态。 */
    @Transactional
    public void deleteBinding(String id, String bindingId) {
        CollectDemand demand = require(id);
        DemandSource ds = requireBinding(id, bindingId);
        if (DemandStateMachine.ARCHIVED.equals(demand.getStatus())) {
            throw BizException.conflict("已归档需求不可解绑数据源");
        }
        if (bindingJobCount(bindingId) > 0) {
            throw BizException.conflict("该数据源绑定已关联采集任务，请先删除关联任务后再解绑");
        }
        demandSourceMapper.deleteById(bindingId);
        String fromStatus = demand.getStatus();
        syncLegacyBinding(demand);
        String remark = "解绑数据源：" + ds.getSourceKey() + "（" + ds.getSourceId() + "）";
        saveHistory(demand, "解绑数据源", fromStatus, remark);
        auditService.record("demand", "unbind_source", id, remark);
    }

    /** 需求数据源绑定列表（脱敏摘要，供详情/任务页展示）。 */
    public List<Map<String, Object>> sourceBindings(String demandId) {
        return bindings(demandId).stream().map(this::bindingVo).toList();
    }

    /** 需求关联任务列表（多源 A 方案：一条绑定一个任务，详情页展示全部任务与来源）。 */
    public List<Map<String, Object>> demandJobs(String demandId) {
        List<CollectJob> jobs = jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                .eq(CollectJob::getDemandId, demandId)
                .orderByAsc(CollectJob::getCreateTime)
                .orderByAsc(CollectJob::getJobId));
        if (jobs.isEmpty()) {
            return List.of();
        }
        Map<String, DemandSource> bindingById = new LinkedHashMap<>();
        for (DemandSource b : bindings(demandId)) {
            bindingById.put(b.getDemandSourceId(), b);
        }
        Set<String> ownerIds = jobs.stream().map(CollectJob::getOwnerId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        Map<String, String> ownerNames = new LinkedHashMap<>();
        if (!ownerIds.isEmpty()) {
            for (SysUser u : userMapper.selectBatchIds(ownerIds)) {
                ownerNames.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername());
            }
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (CollectJob j : jobs) {
            DemandSource binding = j.getDemandSourceId() == null ? null : bindingById.get(j.getDemandSourceId());
            String sourceKey = StringUtils.hasText(j.getSourceKey()) ? j.getSourceKey()
                    : (binding == null ? null : binding.getSourceKey());
            String sourceId = StringUtils.hasText(j.getSourceId()) ? j.getSourceId()
                    : (binding == null ? null : binding.getSourceId());
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("jobId", j.getJobId());
            vo.put("jobName", j.getJobName());
            vo.put("demandId", j.getDemandId());
            vo.put("demandSourceId", j.getDemandSourceId());
            vo.put("sourceKey", sourceKey);
            vo.put("sourceId", sourceId);
            SourceApi.SourceBrief brief = sourceId == null ? null : sourceApi.sourceBrief(sourceId);
            vo.put("sourceName", brief == null ? null : brief.sourceName());
            vo.put("jobStatus", j.getJobStatus());
            vo.put("lastExecStatus", j.getLastExecStatus());
            vo.put("lastExecTime", j.getLastExecTime());
            vo.put("cronExpr", j.getCronExpr());
            vo.put("ownerId", j.getOwnerId());
            vo.put("ownerName", ownerNames.getOrDefault(j.getOwnerId(), j.getOwnerId()));
            vo.put("createTime", j.getCreateTime());
            list.add(vo);
        }
        return list;
    }

    /**
     * 变更：已关联数据源/任务的需求更换数据源或任务，版本 +1，不重新审核。
     */
    @Transactional
    public CollectDemand change(String id, DemandChangeDTO dto) {
        CollectDemand demand = require(id);
        if (DemandStateMachine.ARCHIVED.equals(demand.getStatus())) {
            throw BizException.conflict("已归档需求不可变更");
        }
        assertNoPendingFieldAdd(id);
        boolean hasJob = hasJob(demand);
        if (!StringUtils.hasText(demand.getSourceId()) && !hasJob) {
            throw BizException.conflict("需求尚未关联数据源或任务，暂不支持变更");
        }
        String sourceId = normalizeSourceId(dto.getSourceId());
        if (sourceId == null) {
            throw BizException.badRequest("变更后必须关联数据源");
        }
        SourceApi.AuthCheck check = checkSource(sourceId);
        demand.setSourceId(sourceId);
        demand.setSourceType(check.sourceType());
        // 多源兼容：更换默认绑定（或首条绑定）的 sourceId，并同步任务冗余 source_id；无绑定时补建默认绑定
        DemandSource targetBinding = defaultOrFirstBinding(id);
        LocalDateTime changeNow = LocalDateTime.now();
        if (targetBinding != null) {
            targetBinding.setSourceId(sourceId);
            targetBinding.setUpdateTime(changeNow);
            demandSourceMapper.updateById(targetBinding);
            jobMapper.update(null, new LambdaUpdateWrapper<CollectJob>()
                    .eq(CollectJob::getDemandSourceId, targetBinding.getDemandSourceId())
                    .set(CollectJob::getSourceId, sourceId));
        } else {
            DemandSource ds = new DemandSource();
            ds.setDemandSourceId(Ids.id("DS"));
            ds.setTenantId("default");
            ds.setDemandId(id);
            ds.setSourceId(sourceId);
            ds.setSourceKey("default");
            ds.setSourceConfig(demand.getSourceConfig());
            ds.setSortNo(1);
            ds.setStatus("启用");
            ds.setCreateTime(changeNow);
            ds.setUpdateTime(changeNow);
            demandSourceMapper.insert(ds);
        }
        if (StringUtils.hasText(dto.getJobId())) {
            CollectJob job = jobMapper.selectById(dto.getJobId());
            if (job == null || !id.equals(job.getDemandId())) {
                throw BizException.badRequest("仅可更换该需求已关联的任务");
            }
            demand.setJobId(job.getJobId());
        }
        if (StringUtils.hasText(demand.getSourceId()) && !StringUtils.hasText(demand.getJobId())) {
            // 兼容历史数据：未回填 job_id 但已存在任务时，取最新任务作为关联任务
            CollectJob latest = latestJob(id);
            if (latest != null) {
                demand.setJobId(latest.getJobId());
            }
        }
        int fromVersion = demand.getVersion();
        int newVersion = fromVersion + 1;
        // 变更只更换关联数据源/任务，字段映射需随版本继承，否则新版本字段清单为空
        copyMappingsToVersion(id, fromVersion, newVersion);
        demand.setVersion(newVersion);
        String fromStatus = demand.getStatus();
        demand.setStatus(deriveProgressStatus(demand));
        demandMapper.updateById(demand);
        saveHistory(demand, "需求变更", fromStatus,
                "变更关联：数据源 " + sourceId + (StringUtils.hasText(demand.getJobId())
                        ? "，任务 " + demand.getJobId() : ""));
        auditService.record("demand", "change", id,
                "变更关联：数据源 " + sourceId + (StringUtils.hasText(demand.getJobId())
                        ? "，任务 " + demand.getJobId() : ""));
        return demand;
    }

    @Transactional
    public CollectDemand updateMappings(String id, List<DemandDTO.FieldItem> fields) {
        CollectDemand demand = require(id);
        SecurityUtils.assertOwnerOrAdmin(demand.getOwnerId(), "仅可编辑本人创建的需求");
        if (!List.of(DemandStateMachine.PENDING, DemandStateMachine.REJECTED, DemandStateMachine.DEVELOPING)
                .contains(demand.getStatus())) {
            throw BizException.conflict("当前状态不允许调整映射，请先编辑需求生成新版本");
        }
        assertNoPendingFieldAdd(id);
        saveMappings(id, demand.getVersion(), fields);
        demand.setFieldList(writeJson(fields));
        demandMapper.updateById(demand);
        auditService.record("demand", "mapping_update", id, "更新字段映射，共 " + fields.size() + " 个字段");
        return demand;
    }

    /**
     * 技术映射补全：审核通过后由执行者补全源字段、结果表 key、类型/转换/校验规则等，不改业务字段与版本、不重新审核。
     * 结果表已有数据时锁定 tableKey；调整后清理旧空表、按新表 key 建表/补列，并重置关联任务水位便于重跑补采。
     */
    @Transactional
    public CollectDemand updateTechnicalMappings(String id, List<DemandDTO.FieldItem> fields) {
        CollectDemand demand = require(id);
        if (!List.of(DemandStateMachine.DEVELOPING, DemandStateMachine.COLLECTING, DemandStateMachine.DONE)
                .contains(demand.getStatus())) {
            throw BizException.conflict("仅审核通过后的需求可补全技术映射，当前：" + demand.getStatus());
        }
        assertNoPendingFieldAdd(id);
        if (fields == null || fields.isEmpty()) {
            throw BizException.badRequest("字段映射不能为空");
        }
        List<FieldMapping> existing = mappings(id);
        // 目标字段允许跨结果表重名：按「结果表 + 目标字段」定位，单表内仍唯一
        Map<String, List<FieldMapping>> existingByField = new LinkedHashMap<>();
        for (FieldMapping m : existing) {
            existingByField.computeIfAbsent(String.valueOf(m.getResultField()).toLowerCase(Locale.ROOT),
                    k -> new ArrayList<>()).add(m);
        }
        List<ResultTableMeta> metas = resultTableService.listByDemand(id);
        boolean locked = hasResultData(metas);
        Map<String, DemandDTO.FieldItem> incoming = new LinkedHashMap<>();
        Set<String> submitted = new HashSet<>();
        for (DemandDTO.FieldItem item : fields) {
            if (item == null) {
                continue;
            }
            String rf = String.valueOf(item.getResultField() == null ? "" : item.getResultField()).trim();
            if (rf.isEmpty()) {
                throw BizException.badRequest("目标字段不能为空");
            }
            String lower = rf.toLowerCase(Locale.ROOT);
            String key = DemandApi.normalizeTableKey(item.getTableKey());
            if (!key.isEmpty() && !key.matches("[A-Za-z0-9_]{1,40}")) {
                throw BizException.badRequest("所属结果表不合法（仅字母/数字/下划线，长度≤40）：" + key);
            }
            if (!submitted.add(key.toLowerCase(Locale.ROOT) + "::" + lower)) {
                throw BizException.conflict("字段重复：" + rf);
            }
            String finalKey = key;
            List<FieldMapping> candidates = existingByField.getOrDefault(lower, List.of()).stream()
                    .filter(m -> !incoming.containsKey(m.getMappingId()))
                    .toList();
            if (candidates.isEmpty()) {
                throw BizException.badRequest("目标字段不存在，技术映射补全仅支持更新已有字段：" + rf);
            }
            // 优先按所属结果表精确匹配；跨表重名且未指定结果表时仅允许唯一候选
            FieldMapping old = candidates.stream()
                    .filter(m -> DemandApi.normalizeTableKey(m.getTableKey()).equals(finalKey))
                    .findFirst()
                    .orElse(candidates.size() == 1 ? candidates.get(0) : null);
            if (old == null) {
                throw BizException.conflict("存在多个同名字段「" + rf + "」，请先明确所属结果表");
            }
            String oldKey = DemandApi.normalizeTableKey(old.getTableKey());
            if (locked && !oldKey.equals(key)) {
                throw BizException.conflict("结果表已有采集数据，不允许调整所属结果表：" + rf);
            }
            String sf = StringUtils.hasText(item.getSourceField()) ? item.getSourceField().trim() : null;
            String dv = StringUtils.hasText(item.getDefaultValue()) ? item.getDefaultValue() : null;
            if (sf == null && dv == null) {
                throw BizException.badRequest("字段「" + rf + "」必须填写源字段或默认值");
            }
            DemandDTO.FieldItem normalized = new DemandDTO.FieldItem();
            normalized.setResultField(old.getResultField());
            normalized.setSourceField(sf);
            normalized.setTableKey(key);
            normalized.setDataType(StringUtils.hasText(item.getDataType()) ? item.getDataType() : "字符串");
            normalized.setTransformRule(item.getTransformRule());
            normalized.setValidateRule(item.getValidateRule());
            normalized.setDefaultValue(dv);
            normalized.setIsRequired(Boolean.TRUE.equals(item.getIsRequired()));
            // 业务含义：未填时沿用原值，原值也为空则默认取目标字段
            normalized.setBizMeaning(StringUtils.hasText(item.getBizMeaning()) ? item.getBizMeaning().trim()
                    : (StringUtils.hasText(old.getBizMeaning()) ? old.getBizMeaning() : old.getResultField()));
            incoming.put(old.getMappingId(), normalized);
        }
        List<String> absent = existing.stream()
                .filter(m -> !incoming.containsKey(m.getMappingId()))
                .map(FieldMapping::getResultField)
                .toList();
        if (!absent.isEmpty()) {
            throw BizException.badRequest("请提交全部字段的技术映射，缺少：" + String.join("、", absent));
        }
        LocalDateTime now = LocalDateTime.now();
        Map<String, List<DemandApi.Mapping>> grouped = new LinkedHashMap<>();
        List<DemandDTO.FieldItem> snapshot = new ArrayList<>();
        boolean footprintChanged = false;
        for (FieldMapping m : existing) {
            DemandDTO.FieldItem item = incoming.get(m.getMappingId());
            String oldSource = StringUtils.hasText(m.getSourceField()) ? m.getSourceField().trim() : null;
            if (!Objects.equals(oldSource, item.getSourceField())
                    || !DemandApi.normalizeTableKey(m.getTableKey()).equals(item.getTableKey())) {
                footprintChanged = true;
            }
            m.setSourceField(item.getSourceField());
            m.setTableKey(item.getTableKey());
            m.setDataType(item.getDataType());
            m.setTransformRule(item.getTransformRule());
            m.setValidateRule(item.getValidateRule());
            m.setDefaultValue(item.getDefaultValue());
            m.setIsRequired(Boolean.TRUE.equals(item.getIsRequired()) ? 1 : 0);
            m.setBizMeaning(item.getBizMeaning());
            m.setUpdateTime(now);
            mappingMapper.updateById(m);
            snapshot.add(toFieldItem(m));
            String key = DemandApi.normalizeTableKey(m.getTableKey());
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(new DemandApi.Mapping(
                    m.getResultField(), m.getSourceField(), m.getDataType(), m.getTransformRule(),
                    m.getValidateRule(), m.getDefaultValue(), m.getIsRequired() != null && m.getIsRequired() == 1,
                    key, m.getBizMeaning()));
        }
        demand.setFieldList(writeJson(snapshot));
        demandMapper.updateById(demand);
        // 结果表同步：清理不再使用的旧空表，按最新 tableKey 建表/补列
        for (ResultTableMeta meta : metas) {
            String oldKey = ResultTableService.normalizeTableKey(meta.getTableKey());
            if (!grouped.containsKey(oldKey)) {
                resultTableService.discardEmptyTable(id, oldKey);
            }
        }
        for (Map.Entry<String, List<DemandApi.Mapping>> entry : grouped.entrySet()) {
            String key = entry.getKey();
            resultTableService.ensureTable(id, key, key.isEmpty() ? null : key,
                    ResultTableService.displayNameOf(demand.getResultTableName(), demand.getDemandName(), key),
                    entry.getValue());
        }
        // 仅当源字段/所属结果表发生变化时才重置关联任务水位；仅调整类型/转换/校验等配置时保留水位
        List<CollectJob> linkedJobs = jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                .eq(CollectJob::getDemandId, id));
        if (footprintChanged) {
            for (CollectJob job : linkedJobs) {
                watermarkMapper.delete(new LambdaQueryWrapper<WatermarkStore>()
                        .eq(WatermarkStore::getJobId, job.getJobId()));
            }
        }
        List<String> missing = missingSourceFields(mappings(id));
        String remark = "补全技术映射，共 " + existing.size() + " 个字段"
                + (missing.isEmpty() ? "" : "，仍有 " + missing.size() + " 个字 段待补全")
                + (linkedJobs.isEmpty() ? ""
                : footprintChanged ? "，已重置 " + linkedJobs.size() + " 个关联任务水位"
                : "，源字段/结果表未变更，保留任务水位");
        saveHistory(demand, "技术映射补全", demand.getStatus(), remark);
        auditService.record("demand", "mapping_technical_update", id, remark);
        return demand;
    }

    @Transactional
    public CollectDemand approve(String id, String opinion, boolean highRiskConfirm) {
        CollectDemand demand = require(id);
        if (!DemandStateMachine.PENDING.equals(demand.getStatus())) {
            throw BizException.conflict("仅待审核需求可审批，当前：" + demand.getStatus());
        }
        DemandFieldAdd pendingAdd = pendingFieldAdd(id);
        if (pendingAdd != null) {
            return approveFieldAdd(pendingAdd, demand, opinion, highRiskConfirm);
        }
        authAppService.record("DEMAND", id, "通过", opinion, highRiskConfirm);
        String fromStatus = demand.getStatus();
        demand.setStatus(DemandStateMachine.next(demand.getStatus(), DemandStateMachine.APPROVE));
        // 审核通过：无数据源 → 开发中；已有关联（历史数据）则按关联关系直接进入采集中/已完成
        demand.setStatus(deriveProgressStatus(demand));
        demandMapper.updateById(demand);
        saveHistory(demand, "审核通过", fromStatus, "审批通过：" + safe(opinion));
        auditService.record("demand", "approve", id, "审批通过：" + safe(opinion));
        // 需求 ↔ 采集结果表 1:N：审批通过即按当前版本字段映射分组建表（首次采集还会幂等补齐列）
        Map<String, List<DemandApi.Mapping>> grouped = new LinkedHashMap<>();
        for (DemandApi.Mapping m : mappingsOf(id, demand.getVersion())) {
            String key = DemandApi.normalizeTableKey(m.tableKey());
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(m);
        }
        if (grouped.isEmpty()) {
            grouped.put("", List.of());
        }
        for (Map.Entry<String, List<DemandApi.Mapping>> entry : grouped.entrySet()) {
            String key = entry.getKey();
            resultTableService.ensureTable(id, key, key.isEmpty() ? null : key,
                    ResultTableService.displayNameOf(demand.getResultTableName(), demand.getDemandName(), key),
                    entry.getValue());
        }
        return demand;
    }

    @Transactional
    public CollectDemand reject(String id, String opinion) {
        CollectDemand demand = require(id);
        if (!DemandStateMachine.PENDING.equals(demand.getStatus())) {
            throw BizException.conflict("仅待审核需求可驳回，当前：" + demand.getStatus());
        }
        if (!StringUtils.hasText(opinion)) {
            throw BizException.badRequest("驳回意见不能为空");
        }
        DemandFieldAdd pendingAdd = pendingFieldAdd(id);
        if (pendingAdd != null) {
            return rejectFieldAdd(pendingAdd, demand, opinion);
        }
        authAppService.record("DEMAND", id, "驳回", opinion, false);
        String fromStatus = demand.getStatus();
        demand.setStatus(DemandStateMachine.next(demand.getStatus(), DemandStateMachine.REJECT));
        demandMapper.updateById(demand);
        saveHistory(demand, "审核驳回", fromStatus, "审批驳回：" + opinion);
        auditService.record("demand", "reject", id, "审批驳回：" + opinion);
        return demand;
    }

    @Transactional
    public CollectDemand archive(String id) {
        CollectDemand demand = require(id);
        if (!DemandStateMachine.DONE.equals(demand.getStatus())) {
            throw BizException.conflict("仅「已完成」需求可归档，当前：" + demand.getStatus());
        }
        String fromStatus = demand.getStatus();
        demand.setStatus(DemandStateMachine.next(demand.getStatus(), DemandStateMachine.ARCHIVE));
        demandMapper.updateById(demand);
        saveHistory(demand, "需求归档", fromStatus, "需求归档");
        auditService.record("demand", "archive", id, "需求归档");
        return demand;
    }

    // ---------------- 采集中/已完成需求：新增字段审核 ----------------

    /** 采集中/已完成需求针对某张结果表提交新增字段申请：暂入待审核，不影响当前采集。 */
    @Transactional
    public Map<String, Object> submitFieldAdd(String id, String tableKey, List<DemandDTO.FieldItem> fields) {
        CollectDemand demand = require(id);
        if (!List.of(DemandStateMachine.COLLECTING, DemandStateMachine.DONE).contains(demand.getStatus())) {
            throw BizException.conflict("仅「采集中」或「已完成」需求可新增字段，当前：" + demand.getStatus());
        }
        assertNoPendingFieldAdd(id);
        if (fields == null || fields.isEmpty()) {
            throw BizException.badRequest("请至少添加 1 个新增字段");
        }
        String key = DemandApi.normalizeTableKey(tableKey);
        ResultTableMeta meta = resultTableService.get(id, key);
        List<FieldMapping> existing = mappingMapper.selectList(new LambdaQueryWrapper<FieldMapping>()
                .eq(FieldMapping::getDemandId, id)
                .eq(FieldMapping::getVersion, demand.getVersion())
                .eq(FieldMapping::getTableKey, key));
        if (meta == null && existing.isEmpty()) {
            throw BizException.badRequest("结果表不存在：" + tableLabel(key));
        }
        Set<String> used = existing.stream()
                .map(m -> String.valueOf(m.getResultField()).toLowerCase(Locale.ROOT))
                .collect(Collectors.toCollection(HashSet::new));
        List<DemandDTO.FieldItem> cleaned = new ArrayList<>();
        for (DemandDTO.FieldItem item : fields) {
            if (item == null) {
                continue;
            }
            String rf = String.valueOf(item.getResultField() == null ? "" : item.getResultField()).trim();
            if (rf.isEmpty()) {
                throw BizException.badRequest("目标字段不能为空");
            }
            if (!used.add(rf.toLowerCase(Locale.ROOT))) {
                throw BizException.conflict("字段已存在或重复：" + rf);
            }
            DemandDTO.FieldItem copy = new DemandDTO.FieldItem();
            copy.setResultField(rf);
            copy.setSourceField(StringUtils.hasText(item.getSourceField()) ? item.getSourceField().trim() : null);
            copy.setTableKey(key);
            copy.setDataType(StringUtils.hasText(item.getDataType()) ? item.getDataType() : "字符串");
            copy.setTransformRule(item.getTransformRule());
            copy.setValidateRule(item.getValidateRule());
            copy.setDefaultValue(item.getDefaultValue());
            copy.setIsRequired(Boolean.TRUE.equals(item.getIsRequired()));
            copy.setBizMeaning(StringUtils.hasText(item.getBizMeaning()) ? item.getBizMeaning().trim() : rf);
            cleaned.add(copy);
        }
        if (cleaned.isEmpty()) {
            throw BizException.badRequest("请至少添加 1 个新增字段");
        }
        DemandFieldAdd req = new DemandFieldAdd();
        req.setRequestId(Ids.id("FA"));
        req.setDemandId(id);
        req.setTableKey(key);
        req.setFieldsJson(writeJson(cleaned));
        req.setStatus("待审核");
        req.setPrevStatus(demand.getStatus());
        req.setSubmitterId(SecurityUtils.userId());
        req.setSubmitTime(LocalDateTime.now());
        fieldAddMapper.insert(req);
        // 暂入待审核等待审批；采集执行只读取当前版本已有映射，不受影响
        String fromStatus = demand.getStatus();
        demand.setStatus(DemandStateMachine.PENDING);
        demandMapper.updateById(demand);
        saveHistory(demand, "新增字段提交", fromStatus,
                "申请新增字段 " + cleaned.size() + " 个（结果表：" + tableLabel(key) + "），待审核");
        auditService.record("demand", "field_add_submit", id,
                "申请新增字段 " + cleaned.size() + " 个（结果表：" + tableLabel(key) + "），待审核");
        return fieldAddVo(req);
    }

    public List<Map<String, Object>> listFieldAdds(String demandId) {
        return fieldAddMapper.selectList(new LambdaQueryWrapper<DemandFieldAdd>()
                        .eq(DemandFieldAdd::getDemandId, demandId)
                        .orderByDesc(DemandFieldAdd::getSubmitTime)
                        .last("limit 50"))
                .stream().map(this::fieldAddVo).toList();
    }

    private CollectDemand approveFieldAdd(DemandFieldAdd req, CollectDemand demand, String opinion, boolean highRisk) {
        authAppService.record("DEMAND", demand.getDemandId(), "通过", opinion, highRisk);
        String key = DemandApi.normalizeTableKey(req.getTableKey());
        List<DemandDTO.FieldItem> newItems = parseFieldItems(req.getFieldsJson());
        if (newItems.isEmpty()) {
            throw BizException.badRequest("字段新增申请内容为空");
        }
        List<FieldMapping> existingAll = mappingMapper.selectList(new LambdaQueryWrapper<FieldMapping>()
                .eq(FieldMapping::getDemandId, demand.getDemandId())
                .eq(FieldMapping::getVersion, demand.getVersion())
                .orderByAsc(FieldMapping::getCreateTime));
        Set<String> used = existingAll.stream()
                .filter(m -> DemandApi.normalizeTableKey(m.getTableKey()).equals(key))
                .map(m -> String.valueOf(m.getResultField()).toLowerCase(Locale.ROOT))
                .collect(Collectors.toCollection(HashSet::new));
        LocalDateTime now = LocalDateTime.now();
        List<DemandDTO.FieldItem> normalized = new ArrayList<>();
        int seq = 0;
        for (DemandDTO.FieldItem item : newItems) {
            String rf = item.getResultField() == null ? "" : item.getResultField().trim();
            if (rf.isEmpty()) {
                throw BizException.badRequest("目标字段不能为空");
            }
            if (!used.add(rf.toLowerCase(Locale.ROOT))) {
                throw BizException.conflict("字段已存在：" + rf);
            }
            String sf = StringUtils.hasText(item.getSourceField()) ? item.getSourceField().trim() : null;
            String dt = StringUtils.hasText(item.getDataType()) ? item.getDataType() : "字符串";
            FieldMapping m = new FieldMapping();
            m.setMappingId(Ids.mappingId());
            m.setDemandId(demand.getDemandId());
            m.setVersion(demand.getVersion());
            m.setResultField(rf);
            m.setSourceField(sf);
            m.setTableKey(key);
            m.setDataType(dt);
            m.setTransformRule(item.getTransformRule());
            m.setValidateRule(item.getValidateRule());
            m.setDefaultValue(item.getDefaultValue());
            m.setIsRequired(Boolean.TRUE.equals(item.getIsRequired()) ? 1 : 0);
            // 业务含义为空时默认取目标字段（可自行修改）
            m.setBizMeaning(StringUtils.hasText(item.getBizMeaning()) ? item.getBizMeaning().trim() : rf);
            // 新增字段 create_time 递增 1ms，保证映射顺序稳定（物理列名生成依赖顺序）
            LocalDateTime t = now.plusNanos((long) (++seq) * 1_000_000L);
            m.setCreateTime(t);
            m.setUpdateTime(t);
            mappingMapper.insert(m);

            DemandDTO.FieldItem copy = new DemandDTO.FieldItem();
            copy.setResultField(rf);
            copy.setSourceField(sf);
            copy.setTableKey(key);
            copy.setDataType(dt);
            copy.setTransformRule(item.getTransformRule());
            copy.setValidateRule(item.getValidateRule());
            copy.setDefaultValue(item.getDefaultValue());
            copy.setIsRequired(Boolean.TRUE.equals(item.getIsRequired()));
            copy.setBizMeaning(m.getBizMeaning());
            normalized.add(copy);
        }
        // 更新需求字段清单快照（旧字段在前、新增字段追加在后）
        List<DemandDTO.FieldItem> merged = new ArrayList<>();
        for (FieldMapping m : existingAll) {
            merged.add(toFieldItem(m));
        }
        merged.addAll(normalized);
        demand.setFieldList(writeJson(merged));
        // 结果表补列并刷新列映射（已有行新增列为空，后续采集写入新字段）
        ResultTableMeta meta = resultTableService.get(demand.getDemandId(), key);
        String displayName = meta != null && StringUtils.hasText(meta.getDisplayName()) ? meta.getDisplayName()
                : ResultTableService.displayNameOf(demand.getResultTableName(), demand.getDemandName(), key);
        resultTableService.ensureTable(demand.getDemandId(), key, key.isEmpty() ? null : key,
                displayName, mappingSnapshot(demand.getDemandId(), key));
        req.setStatus("已通过");
        req.setApproverId(SecurityUtils.userId());
        req.setApproveTime(LocalDateTime.now());
        req.setOpinion(opinion);
        fieldAddMapper.updateById(req);
        String fromStatus = demand.getStatus();
        demand.setStatus(restoreStatus(req, demand));
        demandMapper.updateById(demand);
        saveHistory(demand, "新增字段通过", fromStatus,
                "审核通过新增字段 " + normalized.size() + " 个（结果表：" + tableLabel(key) + "）");
        auditService.record("demand", "field_add_approve", demand.getDemandId(),
                "审核通过新增字段 " + normalized.size() + " 个（结果表：" + tableLabel(key) + "）");
        return demand;
    }

    private CollectDemand rejectFieldAdd(DemandFieldAdd req, CollectDemand demand, String opinion) {
        authAppService.record("DEMAND", demand.getDemandId(), "驳回", opinion, false);
        req.setStatus("已驳回");
        req.setApproverId(SecurityUtils.userId());
        req.setApproveTime(LocalDateTime.now());
        req.setOpinion(opinion);
        fieldAddMapper.updateById(req);
        // 驳回不修改映射与结果表，需求状态回到原状态
        String fromStatus = demand.getStatus();
        demand.setStatus(restoreStatus(req, demand));
        demandMapper.updateById(demand);
        saveHistory(demand, "新增字段驳回", fromStatus,
                "驳回新增字段申请（结果表：" + tableLabel(req.getTableKey()) + "）：" + opinion);
        auditService.record("demand", "field_add_reject", demand.getDemandId(),
                "驳回新增字段申请（结果表：" + tableLabel(req.getTableKey()) + "）：" + opinion);
        return demand;
    }

    /** 审核结束回到原状态：按关联关系派生（采集中/已完成），异常时回退提交前状态。 */
    private String restoreStatus(DemandFieldAdd req, CollectDemand demand) {
        String derived = deriveProgressStatus(demand);
        if (List.of(DemandStateMachine.COLLECTING, DemandStateMachine.DONE).contains(derived)) {
            return derived;
        }
        return StringUtils.hasText(req.getPrevStatus()) ? req.getPrevStatus() : derived;
    }

    private void assertNoPendingFieldAdd(String demandId) {
        if (pendingFieldAdd(demandId) != null) {
            throw BizException.conflict("存在待审核的字段新增申请，请先完成审核");
        }
    }

    private DemandFieldAdd pendingFieldAdd(String demandId) {
        return fieldAddMapper.selectList(new LambdaQueryWrapper<DemandFieldAdd>()
                .eq(DemandFieldAdd::getDemandId, demandId)
                .eq(DemandFieldAdd::getStatus, "待审核")
                .orderByDesc(DemandFieldAdd::getSubmitTime)
                .last("limit 1")).stream().findFirst().orElse(null);
    }

    private Map<String, Object> fieldAddVo(DemandFieldAdd r) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("requestId", r.getRequestId());
        vo.put("demandId", r.getDemandId());
        vo.put("tableKey", r.getTableKey() == null ? "" : r.getTableKey());
        vo.put("fields", parseFieldItems(r.getFieldsJson()));
        vo.put("status", r.getStatus());
        vo.put("prevStatus", r.getPrevStatus());
        vo.put("submitterId", r.getSubmitterId());
        vo.put("submitTime", r.getSubmitTime());
        vo.put("approverId", r.getApproverId());
        vo.put("approveTime", r.getApproveTime());
        vo.put("opinion", r.getOpinion());
        return vo;
    }

    private List<DemandDTO.FieldItem> parseFieldItems(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<DemandDTO.FieldItem>>() {
            });
        } catch (Exception e) {
            log.warn("字段新增申请解析失败", e);
            return List.of();
        }
    }

    private DemandDTO.FieldItem toFieldItem(FieldMapping m) {
        DemandDTO.FieldItem item = new DemandDTO.FieldItem();
        item.setResultField(m.getResultField());
        item.setSourceField(m.getSourceField());
        item.setTableKey(DemandApi.normalizeTableKey(m.getTableKey()));
        item.setDataType(StringUtils.hasText(m.getDataType()) ? m.getDataType() : "字符串");
        item.setTransformRule(m.getTransformRule());
        item.setValidateRule(m.getValidateRule());
        item.setDefaultValue(m.getDefaultValue());
        item.setIsRequired(m.getIsRequired() != null && m.getIsRequired() == 1);
        item.setBizMeaning(m.getBizMeaning());
        return item;
    }

    private String tableLabel(String tableKey) {
        String key = DemandApi.normalizeTableKey(tableKey);
        return key.isEmpty() ? "默认表" : key;
    }

    public List<ApprovalRecord> approvals(String bizId) {
        return authAppService.records("DEMAND", bizId);
    }

    /** 待补全源字段/默认值的目标字段列表（按当前版本映射）。 */
    private List<String> missingSourceFields(List<FieldMapping> list) {
        List<String> missing = new ArrayList<>();
        if (list == null) {
            return missing;
        }
        for (FieldMapping m : list) {
            if (!StringUtils.hasText(m.getSourceField()) && !StringUtils.hasText(m.getDefaultValue())) {
                missing.add(m.getResultField());
            }
        }
        return missing;
    }

    /** 结果表是否有采集数据（有数据时锁定 tableKey 调整）。 */
    private boolean hasResultData(List<ResultTableMeta> metas) {
        if (metas == null) {
            return false;
        }
        for (ResultTableMeta meta : metas) {
            if (meta.getRowCount() != null && meta.getRowCount() > 0) {
                return true;
            }
        }
        return false;
    }

    /** 强校验：需求当前版本字段映射必须完整（每个字段都配置源字段或默认值），否则拒绝建任务/启用/执行。 */
    public void assertMappingsComplete(String demandId) {
        List<FieldMapping> list = mappings(demandId);
        if (list.isEmpty()) {
            throw BizException.conflict("需求尚未配置字段映射，请先补全技术映射");
        }
        List<String> missing = missingSourceFields(list);
        if (!missing.isEmpty()) {
            throw BizException.conflict("技术映射不完整，以下字段缺少源字段或默认值："
                    + String.join("、", missing) + "；请由执行者在需求详情「补全技术映射」后再操作");
        }
    }

    /** 供 M8 建任务时校验（单源兼容）：已审核通过、已关联数据源且未关联任务。 */
    public void assertJobCreatable(String demandId) {
        CollectDemand demand = require(demandId);
        List<DemandSource> list = bindings(demandId);
        if (list.size() > 1) {
            throw BizException.badRequest("需求绑定了多个数据源，请指定要采集的数据源绑定（demandSourceId）");
        }
        requireJobBinding(demandId, list.isEmpty() ? null : list.get(0).getDemandSourceId());
    }

    /**
     * 多源建任务绑定校验：解析并校验目标绑定（需求+绑定关系、启用、未关联任务），
     * 未指定时单绑定自动选取；需求状态允许「采集中」或「已完成」（多源剩余绑定仍可建任务）。
     */
    public DemandApi.Binding requireJobBinding(String demandId, String demandSourceId) {
        CollectDemand demand = require(demandId);
        if (!List.of(DemandStateMachine.COLLECTING, DemandStateMachine.DONE).contains(demand.getStatus())) {
            throw BizException.conflict("仅「采集中」需求可创建任务。当前状态：" + demand.getStatus());
        }
        List<DemandSource> list = bindings(demandId);
        if (list.isEmpty()) {
            if (!StringUtils.hasText(demand.getSourceId())) {
                throw BizException.conflict("需求未关联数据源，请先创建并关联数据源后再创建采集任务");
            }
            if (hasJob(demand)) {
                throw BizException.conflict("需求已关联任务，如需更换请在需求列表使用「变更」");
            }
            // 兼容未回填历史数据：返回隐式默认绑定
            return new DemandApi.Binding(null, demandId, demand.getSourceId(), "default",
                    demand.getSourceConfig(), 1, "启用");
        }
        DemandSource chosen;
        if (StringUtils.hasText(demandSourceId)) {
            chosen = list.stream().filter(b -> demandSourceId.equals(b.getDemandSourceId())).findFirst()
                    .orElseThrow(() -> BizException.badRequest("数据源绑定不属于该需求：" + demandSourceId));
        } else if (list.size() == 1) {
            chosen = list.get(0);
        } else {
            List<DemandSource> enabled = list.stream().filter(b -> "启用".equals(b.getStatus())).toList();
            if (enabled.size() == 1) {
                chosen = enabled.get(0);
            } else {
                throw BizException.badRequest("需求绑定了多个数据源，请指定要采集的数据源绑定（demandSourceId）");
            }
        }
        if (!"启用".equals(chosen.getStatus())) {
            throw BizException.conflict("数据源绑定已停用：" + chosen.getSourceKey());
        }
        if (bindingJobCount(chosen.getDemandSourceId()) > 0) {
            throw BizException.conflict("需求已关联任务（数据源 " + chosen.getSourceKey()
                    + "），如需更换请在需求列表使用「变更」");
        }
        return new DemandApi.Binding(chosen.getDemandSourceId(), demandId, chosen.getSourceId(), chosen.getSourceKey(),
                chosen.getSourceConfig(), chosen.getSortNo(), chosen.getStatus());
    }

    /** 建任务成功：回写需求关联任务，按绑定任务完成情况派生状态。 */
    @Transactional
    public void linkJob(String demandId, String jobId) {
        linkJob(demandId, jobId, null);
    }

    @Transactional
    public void linkJob(String demandId, String jobId, String demandSourceId) {
        CollectDemand demand = require(demandId);
        demand.setJobId(jobId);
        demand.setStatus(deriveProgressStatus(demand));
        demandMapper.updateById(demand);
        String extra = "";
        DemandSource binding = StringUtils.hasText(demandSourceId) ? requireBindingOrNull(demandId, demandSourceId) : null;
        if (binding != null) {
            extra = "（数据源 " + binding.getSourceKey() + "）";
        }
        auditService.record("demand", "bind_job", demandId, "需求关联任务：" + jobId + extra);
    }

    /** 任务删除：解除需求关联，按剩余绑定/任务重新派生状态（回退到采集中/开发中）。 */
    @Transactional
    public void unlinkJob(String jobId) {
        List<CollectDemand> linked = demandMapper.selectList(new LambdaQueryWrapper<CollectDemand>()
                .eq(CollectDemand::getJobId, jobId));
        for (CollectDemand demand : linked) {
            CollectJob latest = latestJobExcept(demand.getDemandId(), jobId);
            demand.setJobId(latest == null ? null : latest.getJobId());
            // 已归档需求不参与状态派生，仅解除任务指针
            if (!DemandStateMachine.ARCHIVED.equals(demand.getStatus())) {
                demand.setStatus(deriveProgressStatus(demand));
            }
            demandMapper.updateById(demand);
        }
    }

    private boolean hasJob(CollectDemand demand) {
        if (StringUtils.hasText(demand.getJobId())) {
            return true;
        }
        return jobMapper.selectCount(new LambdaQueryWrapper<CollectJob>()
                .eq(CollectJob::getDemandId, demand.getDemandId())) > 0;
    }

    private CollectJob latestJob(String demandId) {
        List<CollectJob> jobs = jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                .eq(CollectJob::getDemandId, demandId)
                .orderByDesc(CollectJob::getCreateTime)
                .last("limit 1"));
        return jobs.isEmpty() ? null : jobs.get(0);
    }

    private CollectJob latestJobExcept(String demandId, String excludeJobId) {
        List<CollectJob> jobs = jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                .eq(CollectJob::getDemandId, demandId)
                .ne(StringUtils.hasText(excludeJobId), CollectJob::getJobId, excludeJobId)
                .orderByDesc(CollectJob::getCreateTime)
                .last("limit 1"));
        return jobs.isEmpty() ? null : jobs.get(0);
    }

    // ---------------- 多源绑定内部辅助 ----------------

    public List<DemandSource> bindings(String demandId) {
        return demandSourceMapper.selectList(new LambdaQueryWrapper<DemandSource>()
                .eq(DemandSource::getDemandId, demandId)
                .orderByAsc(DemandSource::getSortNo)
                .orderByAsc(DemandSource::getCreateTime)
                .orderByAsc(DemandSource::getDemandSourceId));
    }

    private DemandSource defaultOrFirstBinding(String demandId) {
        List<DemandSource> list = bindings(demandId);
        if (list.isEmpty()) {
            return null;
        }
        return list.stream().filter(b -> "default".equals(b.getSourceKey())).findFirst().orElse(list.get(0));
    }

    private DemandSource requireBinding(String demandId, String bindingId) {
        DemandSource ds = requireBindingOrNull(demandId, bindingId);
        if (ds == null) {
            throw BizException.notFound("数据源绑定不存在：" + bindingId);
        }
        return ds;
    }

    private DemandSource requireBindingOrNull(String demandId, String bindingId) {
        DemandSource ds = StringUtils.hasText(bindingId) ? demandSourceMapper.selectById(bindingId) : null;
        if (ds == null || !demandId.equals(ds.getDemandId())) {
            return null;
        }
        return ds;
    }

    /** 绑定已关联的任务数（逻辑删除由 @TableLogic 自动过滤）。 */
    public long bindingJobCount(String demandSourceId) {
        if (!StringUtils.hasText(demandSourceId)) {
            return 0;
        }
        return jobMapper.selectCount(new LambdaQueryWrapper<CollectJob>()
                .eq(CollectJob::getDemandSourceId, demandSourceId));
    }

    /** 同步需求兼容字段（collect_demand.source_id/source_type/source_config）与派生状态。 */
    private void syncLegacyBinding(CollectDemand demand) {
        List<DemandSource> list = bindings(demand.getDemandId());
        DemandSource primary = list.stream().filter(b -> "default".equals(b.getSourceKey())).findFirst()
                .orElse(list.isEmpty() ? null : list.get(0));
        String newStatus = demand.getStatus();
        if (!List.of(DemandStateMachine.ARCHIVED, DemandStateMachine.PENDING, DemandStateMachine.REJECTED)
                .contains(demand.getStatus())) {
            newStatus = deriveProgressStatus(demand);
        }
        if (primary == null) {
            demand.setSourceId(null);
            demand.setSourceType(null);
            demand.setSourceConfig(writeJson(Map.of()));
            demand.setStatus(newStatus);
            demandMapper.update(null, new LambdaUpdateWrapper<CollectDemand>()
                    .eq(CollectDemand::getDemandId, demand.getDemandId())
                    .set(CollectDemand::getSourceId, null)
                    .set(CollectDemand::getSourceType, null)
                    .set(CollectDemand::getSourceConfig, demand.getSourceConfig())
                    .set(CollectDemand::getStatus, newStatus));
            return;
        }
        SourceApi.AuthCheck check = sourceApi.checkAuthorization(primary.getSourceId());
        demand.setSourceId(primary.getSourceId());
        demand.setSourceType(check == null ? null : check.sourceType());
        demand.setSourceConfig(StringUtils.hasText(primary.getSourceConfig())
                ? primary.getSourceConfig() : writeJson(Map.of()));
        demand.setStatus(newStatus);
        demandMapper.updateById(demand);
    }

    /** 需求状态派生：无绑定回退旧单源逻辑；有绑定时所有目标绑定均已建任务→已完成，否则采集中。 */
    private String deriveProgressStatus(CollectDemand demand) {
        List<DemandSource> list = bindings(demand.getDemandId());
        if (list.isEmpty()) {
            return DemandStateMachine.progressStatus(StringUtils.hasText(demand.getSourceId()), hasJob(demand));
        }
        boolean allHaveJobs = true;
        for (DemandSource b : list) {
            if (bindingJobCount(b.getDemandSourceId()) == 0) {
                allHaveJobs = false;
                break;
            }
        }
        return DemandStateMachine.progressStatus(true, allHaveJobs);
    }

    private Map<String, Object> bindingVo(DemandSource ds) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("demandSourceId", ds.getDemandSourceId());
        vo.put("demandId", ds.getDemandId());
        vo.put("sourceId", ds.getSourceId());
        vo.put("sourceKey", ds.getSourceKey());
        vo.put("sourceConfig", parseConfigMap(ds.getSourceConfig()));
        vo.put("sortNo", ds.getSortNo());
        vo.put("status", ds.getStatus());
        vo.put("createTime", ds.getCreateTime());
        vo.put("updateTime", ds.getUpdateTime());
        SourceApi.SourceBrief brief = sourceApi.sourceBrief(ds.getSourceId());
        vo.put("sourceName", brief == null ? null : brief.sourceName());
        vo.put("sourceType", brief == null ? null : brief.sourceType());
        vo.put("sourceEnabled", brief != null && brief.enabled());
        vo.put("variableDefs", sourceApi.variableDefs(ds.getSourceId()));
        List<CollectJob> jobs = jobMapper.selectList(new LambdaQueryWrapper<CollectJob>()
                .eq(CollectJob::getDemandSourceId, ds.getDemandSourceId()));
        vo.put("jobCount", jobs.size());
        vo.put("jobIds", jobs.stream().map(CollectJob::getJobId).toList());
        return vo;
    }

    private Map<String, Object> parseConfigMap(String json) {
        if (!StringUtils.hasText(json)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> m = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            return m == null ? new LinkedHashMap<>() : new LinkedHashMap<>(m);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private String normalizeSourceKey(String sourceKey) {
        return StringUtils.hasText(sourceKey) ? sourceKey.trim() : null;
    }

    private void validateSourceKey(String sourceKey) {
        if (!sourceKey.matches("[A-Za-z][A-Za-z0-9_]{0,11}")) {
            throw BizException.badRequest("数据源标识不合法（字母开头，仅字母/数字/下划线，长度≤12）：" + sourceKey);
        }
        if ("__".equals(sourceKey)) {
            throw BizException.badRequest("数据源标识不合法：" + sourceKey);
        }
    }

    /** 需求合规声明：允许用途 / 共享范围上限 / 是否涉及出境（出境评估状态由合规角色维护）。 */
    private void applyUsagePolicy(CollectDemand demand, DemandDTO dto) {
        demand.setUsageLimit(usagePolicyService.normalizeUsageLimit(dto.getUsageLimit()));
        demand.setShareScope(usagePolicyService.normalizeShareScope(dto.getShareScope()));
        demand.setCrossBorder(Boolean.TRUE.equals(dto.getCrossBorder()) ? 1 : 0);
    }

    private String describeUsage(CollectDemand demand) {
        return "，允许用途：" + (StringUtils.hasText(demand.getUsageLimit()) ? demand.getUsageLimit() : "不限制")
                + "，共享范围：" + demand.getShareScope()
                + (demand.getCrossBorder() != null && demand.getCrossBorder() == 1 ? "，涉及数据出境" : "");
    }

    /** 数据源选填：空白统一归一为 null。 */
    private String normalizeSourceId(String sourceId) {
        return StringUtils.hasText(sourceId) ? sourceId.trim() : null;
    }

    /** 数据源选填：已选时必须已登记且启用；未选返回 null（不阻断登记）。 */
    private SourceApi.AuthCheck checkSource(String sourceId) {
        if (sourceId == null) {
            return null;
        }
        SourceApi.AuthCheck check = sourceApi.checkAuthorization(sourceId);
        if (!check.registered() || !check.enabled()) {
            throw BizException.forbidden("数据源不可用：" + check.message());
        }
        return check;
    }

    /** 将指定版本的字段映射复制到新版本（需求变更升版本时保留字段清单与技术映射）。 */
    private void copyMappingsToVersion(String demandId, int fromVersion, int toVersion) {
        List<FieldMapping> source = mappingMapper.selectList(new LambdaQueryWrapper<FieldMapping>()
                .eq(FieldMapping::getDemandId, demandId)
                .eq(FieldMapping::getVersion, fromVersion)
                .orderByAsc(FieldMapping::getCreateTime));
        if (source.isEmpty()) {
            return;
        }
        long exists = mappingMapper.selectCount(new LambdaQueryWrapper<FieldMapping>()
                .eq(FieldMapping::getDemandId, demandId)
                .eq(FieldMapping::getVersion, toVersion));
        if (exists > 0) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        int seq = 0;
        for (FieldMapping src : source) {
            FieldMapping m = new FieldMapping();
            m.setMappingId(Ids.mappingId());
            m.setDemandId(demandId);
            m.setVersion(toVersion);
            m.setResultField(src.getResultField());
            m.setSourceField(src.getSourceField());
            m.setTableKey(src.getTableKey());
            m.setDataType(src.getDataType());
            m.setTransformRule(src.getTransformRule());
            m.setValidateRule(src.getValidateRule());
            m.setDefaultValue(src.getDefaultValue());
            m.setIsRequired(src.getIsRequired());
            m.setBizMeaning(src.getBizMeaning());
            // create_time 递增保证字段顺序与旧版本一致
            m.setCreateTime(now.plusNanos((long) (++seq) * 1_000_000L));
            m.setUpdateTime(now);
            mappingMapper.insert(m);
        }
    }

    /**
     * 字段清单归一（原地修改）：目标字段去空白、超长校验；业务含义为空时默认取目标字段（可自行修改）；
     * 同一结果表内目标字段不得重名（跨结果表允许重名）。
     */
    private void normalizeFieldItems(List<DemandDTO.FieldItem> fields) {
        if (fields == null) {
            return;
        }
        Set<String> seen = new HashSet<>();
        for (DemandDTO.FieldItem item : fields) {
            if (item == null) {
                continue;
            }
            String rf = item.getResultField() == null ? "" : item.getResultField().trim();
            if (rf.isEmpty()) {
                throw BizException.badRequest("目标字段不能为空");
            }
            if (rf.length() > 255) {
                throw BizException.badRequest("目标字段超过 255 个字符：" + rf);
            }
            item.setResultField(rf);
            item.setBizMeaning(StringUtils.hasText(item.getBizMeaning()) ? item.getBizMeaning().trim() : rf);
            String key = DemandApi.normalizeTableKey(item.getTableKey()).toLowerCase(Locale.ROOT)
                    + "::" + rf.toLowerCase(Locale.ROOT);
            if (!seen.add(key)) {
                throw BizException.conflict("同一结果表内目标字段重复：" + rf);
            }
        }
    }

    public void saveMappings(String demandId, int version, List<DemandDTO.FieldItem> fields) {
        if (fields == null || fields.isEmpty()) {
            throw BizException.badRequest("字段映射不能为空");
        }
        normalizeFieldItems(fields);
        long exists = mappingMapper.selectCount(new LambdaQueryWrapper<FieldMapping>()
                .eq(FieldMapping::getDemandId, demandId).eq(FieldMapping::getVersion, version));
        if (exists > 0) {
            mappingMapper.delete(new LambdaQueryWrapper<FieldMapping>()
                    .eq(FieldMapping::getDemandId, demandId).eq(FieldMapping::getVersion, version));
        }
        for (DemandDTO.FieldItem item : fields) {
            FieldMapping m = new FieldMapping();
            m.setMappingId(Ids.mappingId());
            m.setDemandId(demandId);
            m.setVersion(version);
            m.setResultField(item.getResultField().trim());
            m.setSourceField(StringUtils.hasText(item.getSourceField()) ? item.getSourceField().trim() : null);
            String tableKey = DemandApi.normalizeTableKey(item.getTableKey());
            if (!tableKey.isEmpty() && !tableKey.matches("[A-Za-z0-9_]{1,40}")) {
                throw BizException.badRequest("所属结果表不合法（仅字母/数字/下划线，长度≤40）：" + tableKey);
            }
            m.setTableKey(tableKey);
            m.setDataType(StringUtils.hasText(item.getDataType()) ? item.getDataType() : "字符串");
            m.setTransformRule(item.getTransformRule());
            m.setValidateRule(item.getValidateRule());
            m.setDefaultValue(item.getDefaultValue());
            m.setIsRequired(Boolean.TRUE.equals(item.getIsRequired()) ? 1 : 0);
            m.setBizMeaning(item.getBizMeaning());
            m.setCreateTime(LocalDateTime.now());
            m.setUpdateTime(LocalDateTime.now());
            mappingMapper.insert(m);
        }
    }

    private void saveHistory(CollectDemand demand, String action, String fromStatus, String remark) {
        DemandHistory h = new DemandHistory();
        h.setDemandId(demand.getDemandId());
        h.setVersion(demand.getVersion());
        h.setAction(action);
        h.setFromStatus(fromStatus);
        h.setToStatus(demand.getStatus());
        h.setRemark(remark);
        h.setSnapshot(writeJson(demand));
        h.setOperatorId(SecurityUtils.currentOrNull() == null ? "system" : SecurityUtils.userId());
        h.setCreateTime(LocalDateTime.now());
        historyMapper.insert(h);
    }

    /** 审批记录：补充审批人姓名（历史数据 approverName 为空时按 approverId 回退）。 */
    private List<ApprovalRecord> fillApproverNames(List<ApprovalRecord> records) {
        if (records == null || records.isEmpty()) {
            return records;
        }
        Set<String> ids = records.stream().map(ApprovalRecord::getApproverId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        Map<String, String> names = lookupUserNames(ids);
        for (ApprovalRecord r : records) {
            if (!StringUtils.hasText(r.getApproverName())) {
                r.setApproverName(StringUtils.hasText(r.getApproverId())
                        ? names.getOrDefault(r.getApproverId(), r.getApproverId()) : "-");
            }
        }
        return records;
    }

    /** 版本流转：填充操作人姓名，兼容历史记录补充动作与原/新状态。 */
    private void fillHistoryDetails(List<DemandHistory> histories) {
        if (histories == null || histories.isEmpty()) {
            return;
        }
        Set<String> ids = histories.stream().map(DemandHistory::getOperatorId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        Map<String, String> names = lookupUserNames(ids);
        String prevStatus = null;
        Integer prevVersion = null;
        for (int i = histories.size() - 1; i >= 0; i--) {
            DemandHistory h = histories.get(i);
            Map<?, ?> snapshot = readJson(h.getSnapshot(), Map.class, Map.of());
            Object snapshotStatus = snapshot == null ? null : snapshot.get("status");
            String toStatus = StringUtils.hasText(h.getToStatus()) ? h.getToStatus()
                    : (snapshotStatus == null ? null : String.valueOf(snapshotStatus));
            if (!StringUtils.hasText(h.getToStatus())) {
                h.setToStatus(toStatus);
            }
            if (!StringUtils.hasText(h.getFromStatus())) {
                h.setFromStatus(prevStatus);
            }
            if (!StringUtils.hasText(h.getAction())) {
                h.setAction(inferHistoryAction(prevStatus, toStatus, h.getVersion(), prevVersion));
            }
            if (StringUtils.hasText(h.getOperatorId())) {
                h.setOperatorName(names.getOrDefault(h.getOperatorId(), h.getOperatorId()));
            } else {
                h.setOperatorName("系统");
            }
            prevStatus = toStatus;
            prevVersion = h.getVersion();
        }
    }

    private String inferHistoryAction(String fromStatus, String toStatus, Integer version, Integer prevVersion) {
        if (whileBlank(fromStatus) && "待审核".equals(toStatus) && version != null && version == 1) {
            return "需求登记";
        }
        if ("已归档".equals(toStatus)) {
            return "需求归档";
        }
        if (fromStatus != null && !fromStatus.equals(toStatus)) {
            if ("待审核".equals(fromStatus) && "已驳回".equals(toStatus)) {
                return "审核驳回";
            }
            if ("待审核".equals(fromStatus)) {
                return "审核通过";
            }
            if ("待审核".equals(toStatus)) {
                if (version != null && version.equals(prevVersion)) {
                    return "新增字段提交";
                }
                return "编辑提交";
            }
            if ("开发中".equals(toStatus)) {
                return "关联数据源";
            }
        }
        if (version != null && prevVersion != null && version > prevVersion) {
            if ("待审核".equals(toStatus)) {
                return "编辑提交";
            }
            return "需求变更";
        }
        return "状态更新";
    }

    private boolean whileBlank(String s) {
        return !StringUtils.hasText(s) || "null".equals(s);
    }

    private Map<String, String> lookupUserNames(Set<String> ids) {
        Map<String, String> names = new LinkedHashMap<>();
        if (ids == null || ids.isEmpty()) {
            return names;
        }
        for (SysUser u : userMapper.selectBatchIds(ids)) {
            names.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername());
        }
        return names;
    }

    private String writeJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    private <T> T readJson(String json, Class<T> type, T def) {
        if (!StringUtils.hasText(json)) {
            return def;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            return def;
        }
    }

    private String safe(String s) {
        return s == null ? "" : s;
    }

    /** 说明摘要：未填纯文本时从富文本提取，统一截断到 remark 列宽。 */
    private String remarkOf(String remark, String descHtml) {
        if (StringUtils.hasText(remark)) {
            return truncate(remark, 500);
        }
        String plain = HtmlSanitizer.toPlainText(HtmlSanitizer.clean(descHtml));
        return plain == null ? null : truncate(plain, 500);
    }

    private String truncate(String text, int max) {
        return text.length() > max ? text.substring(0, max) : text;
    }

    public Collection<String> statuses() {
        return DemandStateMachine.all();
    }
}
