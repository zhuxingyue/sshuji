package com.company.sdp.module.m2source.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.common.PageResult;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m2source.dto.CollectionServiceActionDTO;
import com.company.sdp.module.m2source.dto.CollectionServiceDTO;
import com.company.sdp.module.m2source.entity.CollectionServiceActionEntity;
import com.company.sdp.module.m2source.entity.CollectionServiceEntity;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m2source.infrastructure.SourceConfigCodec;
import com.company.sdp.module.m2source.mapper.CollectionServiceActionMapper;
import com.company.sdp.module.m2source.mapper.CollectionServiceMapper;
import com.company.sdp.module.m2source.mapper.SourceMapper;
import com.company.sdp.security.SecurityUtils;
import com.company.sdp.security.UserPrincipal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 数据服务（采集服务）可配置目录：
 * 数据服务 → 功能接口 → 请求方式/参数位置/参数定义/结果表定义，页面维护、运行时按配置调用。
 * 原 CollectionServiceCatalog / CollectionResultTables 的静态列表已由 biz/V35 初始化入库。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CollectionServiceCatalogService {

    private static final Set<String> ALLOWED_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> ALLOWED_LOCATIONS = Set.of("QUERY", "BODY");
    private static final String CODE_PATTERN = "[A-Za-z0-9_./-]+";
    private static final String NAME_PATTERN = "[A-Za-z_][A-Za-z0-9_]*";
    private static final String TABLE_PATTERN = "[A-Za-z0-9_]+";

    private final CollectionServiceMapper serviceMapper;
    private final CollectionServiceActionMapper actionMapper;
    private final CollectionServiceNodeService nodeService;
    private final SourceMapper sourceMapper;
    private final SourceConfigCodec configCodec;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    @Value("${sdp.collection-service.base-url:http://127.0.0.1:5600}")
    private String defaultBaseUrl;

    /** 数据源配置下拉/兼容用目录：{defaultBaseUrl, platforms:[{serviceId, platform, name, actions:[...]}]}。 */
    public Map<String, Object> catalog() {
        List<CollectionServiceEntity> services = serviceMapper.selectList(
                new LambdaQueryWrapper<CollectionServiceEntity>()
                        .orderByAsc(CollectionServiceEntity::getSortNo)
                        .orderByAsc(CollectionServiceEntity::getServiceCode));
        List<CollectionServiceActionEntity> actions = actionMapper.selectList(
                new LambdaQueryWrapper<CollectionServiceActionEntity>()
                        .orderByAsc(CollectionServiceActionEntity::getSortNo)
                        .orderByAsc(CollectionServiceActionEntity::getActionCode));
        Map<String, List<CollectionServiceActionEntity>> byService = new LinkedHashMap<>();
        for (CollectionServiceActionEntity action : actions) {
            byService.computeIfAbsent(action.getServiceId(), k -> new ArrayList<>()).add(action);
        }
        List<Map<String, Object>> platforms = new ArrayList<>();
        for (CollectionServiceEntity service : services) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("platform", service.getServiceCode());
            item.put("serviceId", service.getServiceId());
            item.put("serviceCode", service.getServiceCode());
            item.put("name", service.getServiceName());
            item.put("description", service.getDescription());
            item.put("status", service.getStatus());
            item.put("sortNo", service.getSortNo());
            List<Map<String, Object>> actionViews = new ArrayList<>();
            for (CollectionServiceActionEntity action : byService.getOrDefault(service.getServiceId(), List.of())) {
                actionViews.add(actionCatalogView(action));
            }
            item.put("actions", actionViews);
            platforms.add(item);
        }
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("defaultBaseUrl", defaultBaseUrl);
        vo.put("nodes", nodeService.listNodes());
        vo.put("platforms", platforms);
        return vo;
    }

    public PageResult<Map<String, Object>> page(long page, long pageSize, String keyword, String status) {
        LambdaQueryWrapper<CollectionServiceEntity> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(CollectionServiceEntity::getServiceCode, kw)
                    .or().like(CollectionServiceEntity::getServiceName, kw));
        }
        if (StringUtils.hasText(status)) {
            wrapper.eq(CollectionServiceEntity::getStatus, status.trim());
        }
        wrapper.orderByAsc(CollectionServiceEntity::getSortNo).orderByAsc(CollectionServiceEntity::getServiceCode);
        Page<CollectionServiceEntity> p = serviceMapper.selectPage(new Page<>(page, pageSize), wrapper);
        Map<String, Long> counts = new LinkedHashMap<>();
        List<String> ids = p.getRecords().stream().map(CollectionServiceEntity::getServiceId).toList();
        if (!ids.isEmpty()) {
            List<CollectionServiceActionEntity> actions = actionMapper.selectList(
                    new LambdaQueryWrapper<CollectionServiceActionEntity>().in(CollectionServiceActionEntity::getServiceId, ids));
            counts = actions.stream().collect(Collectors.groupingBy(CollectionServiceActionEntity::getServiceId, Collectors.counting()));
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (CollectionServiceEntity service : p.getRecords()) {
            list.add(serviceView(service, counts.getOrDefault(service.getServiceId(), 0L)));
        }
        return new PageResult<>(list, p.getTotal(), p.getCurrent(), p.getSize());
    }

    public Map<String, Object> detail(String serviceId) {
        CollectionServiceEntity service = requireService(serviceId);
        List<CollectionServiceActionEntity> actions = actionMapper.selectList(
                new LambdaQueryWrapper<CollectionServiceActionEntity>()
                        .eq(CollectionServiceActionEntity::getServiceId, serviceId)
                        .orderByAsc(CollectionServiceActionEntity::getSortNo)
                        .orderByAsc(CollectionServiceActionEntity::getActionCode));
        Map<String, Object> vo = serviceView(service, actions.size());
        vo.put("actions", actions.stream().map(this::actionView).toList());
        return vo;
    }

    @Transactional
    public Map<String, Object> createService(CollectionServiceDTO dto) {
        String code = normalizeCode(dto.getServiceCode(), "服务编码");
        String name = requireText(dto.getServiceName(), "服务名称");
        Long exists = serviceMapper.selectCount(new LambdaQueryWrapper<CollectionServiceEntity>()
                .eq(CollectionServiceEntity::getServiceCode, code));
        if (exists != null && exists > 0) {
            throw BizException.badRequest("服务编码已存在：" + code);
        }
        CollectionServiceEntity entity = new CollectionServiceEntity();
        entity.setServiceId(Ids.id("CS"));
        entity.setServiceCode(code);
        entity.setServiceName(name);
        entity.setDescription(trimToNull(dto.getDescription()));
        entity.setStatus(normalizeStatus(dto.getStatus()));
        entity.setSortNo(dto.getSortNo() == null ? 0 : dto.getSortNo());
        UserPrincipal principal = SecurityUtils.currentOrNull();
        entity.setOwnerId(principal == null ? null : principal.getUserId());
        entity.setCreateTime(LocalDateTime.now());
        entity.setUpdateTime(LocalDateTime.now());
        serviceMapper.insert(entity);
        auditService.record("collection-service", "create", entity.getServiceId(),
                "新建数据服务：" + entity.getServiceName() + "（" + entity.getServiceCode() + "）");
        return serviceView(entity, 0);
    }

    @Transactional
    public Map<String, Object> updateService(String serviceId, CollectionServiceDTO dto) {
        CollectionServiceEntity entity = requireService(serviceId);
        String code = normalizeCode(dto.getServiceCode(), "服务编码");
        String name = requireText(dto.getServiceName(), "服务名称");
        Long exists = serviceMapper.selectCount(new LambdaQueryWrapper<CollectionServiceEntity>()
                .eq(CollectionServiceEntity::getServiceCode, code)
                .ne(CollectionServiceEntity::getServiceId, serviceId));
        if (exists != null && exists > 0) {
            throw BizException.badRequest("服务编码已存在：" + code);
        }
        entity.setServiceCode(code);
        entity.setServiceName(name);
        entity.setDescription(trimToNull(dto.getDescription()));
        entity.setStatus(normalizeStatus(dto.getStatus()));
        entity.setSortNo(dto.getSortNo() == null ? entity.getSortNo() : dto.getSortNo());
        entity.setUpdateTime(LocalDateTime.now());
        serviceMapper.updateById(entity);
        auditService.record("collection-service", "update", serviceId,
                "更新数据服务：" + entity.getServiceName() + "（" + entity.getServiceCode() + "）");
        return detail(serviceId);
    }

    @Transactional
    public void deleteService(String serviceId) {
        CollectionServiceEntity entity = requireService(serviceId);
        List<DataSourceEntity> refs = referencingSources(serviceId, null);
        if (!refs.isEmpty()) {
            throw BizException.conflict("数据服务已被 " + refs.size() + " 个数据源引用（"
                    + sourceNames(refs) + "），请先调整数据源后再删除");
        }
        actionMapper.delete(new LambdaQueryWrapper<CollectionServiceActionEntity>()
                .eq(CollectionServiceActionEntity::getServiceId, serviceId));
        serviceMapper.deleteById(serviceId);
        auditService.record("collection-service", "delete", serviceId,
                "删除数据服务：" + entity.getServiceName() + "（" + entity.getServiceCode() + "）");
    }

    @Transactional
    public Map<String, Object> createAction(String serviceId, CollectionServiceActionDTO dto) {
        CollectionServiceEntity service = requireService(serviceId);
        CollectionServiceActionEntity entity = new CollectionServiceActionEntity();
        applyAction(entity, serviceId, dto);
        Long exists = actionMapper.selectCount(new LambdaQueryWrapper<CollectionServiceActionEntity>()
                .eq(CollectionServiceActionEntity::getServiceId, serviceId)
                .eq(CollectionServiceActionEntity::getActionCode, entity.getActionCode()));
        if (exists != null && exists > 0) {
            throw BizException.badRequest("该服务下功能编码已存在：" + entity.getActionCode());
        }
        entity.setActionId(Ids.id("CSA"));
        entity.setServiceId(serviceId);
        entity.setCreateTime(LocalDateTime.now());
        entity.setUpdateTime(LocalDateTime.now());
        actionMapper.insert(entity);
        auditService.record("collection-service", "create-action", entity.getActionId(),
                "新建服务功能：" + service.getServiceName() + " / " + entity.getActionName()
                        + "（" + entity.getHttpMethod() + " " + entity.getEndpoint() + "）");
        return actionView(entity);
    }

    @Transactional
    public Map<String, Object> updateAction(String serviceId, String actionId, CollectionServiceActionDTO dto) {
        CollectionServiceEntity service = requireService(serviceId);
        CollectionServiceActionEntity entity = requireAction(actionId);
        if (!serviceId.equals(entity.getServiceId())) {
            throw BizException.badRequest("功能不属于该数据服务：" + actionId);
        }
        applyAction(entity, serviceId, dto);
        Long exists = actionMapper.selectCount(new LambdaQueryWrapper<CollectionServiceActionEntity>()
                .eq(CollectionServiceActionEntity::getServiceId, serviceId)
                .eq(CollectionServiceActionEntity::getActionCode, entity.getActionCode())
                .ne(CollectionServiceActionEntity::getActionId, actionId));
        if (exists != null && exists > 0) {
            throw BizException.badRequest("该服务下功能编码已存在：" + entity.getActionCode());
        }
        entity.setUpdateTime(LocalDateTime.now());
        actionMapper.updateById(entity);
        auditService.record("collection-service", "update-action", actionId,
                "更新服务功能：" + service.getServiceName() + " / " + entity.getActionName()
                        + "（" + entity.getHttpMethod() + " " + entity.getEndpoint() + "）");
        return actionView(entity);
    }

    @Transactional
    public void deleteAction(String serviceId, String actionId) {
        CollectionServiceEntity service = requireService(serviceId);
        CollectionServiceActionEntity entity = requireAction(actionId);
        if (!serviceId.equals(entity.getServiceId())) {
            throw BizException.badRequest("功能不属于该数据服务：" + actionId);
        }
        List<DataSourceEntity> refs = referencingSources(null, actionId);
        if (!refs.isEmpty()) {
            throw BizException.conflict("服务功能已被 " + refs.size() + " 个数据源引用（"
                    + sourceNames(refs) + "），请先调整数据源后再删除");
        }
        actionMapper.deleteById(actionId);
        auditService.record("collection-service", "delete-action", actionId,
                "删除服务功能：" + service.getServiceName() + " / " + entity.getActionName());
    }

    /** 运行时按 actionId 取最新配置（数据源只存引用，配置更新后无需改数据源）。 */
    public ActionRuntime requireRuntimeAction(String actionId) {
        CollectionServiceActionEntity action = requireAction(actionId);
        CollectionServiceEntity service = serviceMapper.selectById(action.getServiceId());
        if (service == null) {
            throw BizException.badRequest("数据服务不存在：" + action.getServiceId());
        }
        if (!"启用".equals(service.getStatus())) {
            throw BizException.badRequest("数据服务已停用：" + service.getServiceName());
        }
        if (!"启用".equals(action.getStatus())) {
            throw BizException.badRequest("数据服务功能已停用：" + action.getActionName());
        }
        return toRuntime(service, action);
    }

    /** 兼容仅保存 serviceId + endpoint 的数据源：按服务与接口路径匹配功能（匹配不到返回 null）。 */
    public ActionRuntime findRuntimeAction(String serviceId, String endpoint) {
        if (!StringUtils.hasText(serviceId) || !StringUtils.hasText(endpoint)) {
            return null;
        }
        CollectionServiceActionEntity action = actionMapper.selectOne(
                new LambdaQueryWrapper<CollectionServiceActionEntity>()
                        .eq(CollectionServiceActionEntity::getServiceId, serviceId)
                        .eq(CollectionServiceActionEntity::getEndpoint, endpoint.trim())
                        .last("LIMIT 1"));
        return action == null ? null : requireRuntimeAction(action.getActionId());
    }

    public ActionRuntime findRuntimeActionByEndpoint(String endpoint) {
        if (!StringUtils.hasText(endpoint)) {
            return null;
        }
        List<CollectionServiceActionEntity> list = actionMapper.selectList(
                new LambdaQueryWrapper<CollectionServiceActionEntity>()
                        .eq(CollectionServiceActionEntity::getEndpoint, endpoint.trim())
                        .orderByAsc(CollectionServiceActionEntity::getSortNo));
        return list.isEmpty() ? null : requireRuntimeAction(list.get(0).getActionId());
    }

    private ActionRuntime toRuntime(CollectionServiceEntity service, CollectionServiceActionEntity action) {
        return new ActionRuntime(
                action.getActionId(), action.getServiceId(), service.getServiceCode(), service.getServiceName(),
                action.getActionCode(), action.getActionName(), action.getEndpoint(), action.getStatusPath(),
                normalizeMethod(action.getHttpMethod()), normalizeParamLocation(action.getParamLocation()),
                Boolean.TRUE.equals(action.getStatusOnly()),
                action.getWaitTimeoutSeconds(), action.getPollIntervalSeconds(),
                parseParams(action.getParamsJson()), parseResultTables(action.getResultTablesJson()));
    }

    private void applyAction(CollectionServiceActionEntity entity, String serviceId, CollectionServiceActionDTO dto) {
        entity.setActionCode(normalizeCode(dto.getActionCode(), "功能编码"));
        entity.setActionName(requireText(dto.getActionName(), "功能名称"));
        entity.setDescription(trimToNull(dto.getDescription()));
        String endpoint = requireText(dto.getEndpoint(), "触发接口路径");
        if (!endpoint.startsWith("/") && !endpoint.matches("^https?://.*")) {
            throw BizException.badRequest("触发接口路径需以 / 开头或为完整 http(s) 地址");
        }
        entity.setEndpoint(endpoint);
        entity.setStatusPath(trimToNull(dto.getStatusPath()));
        entity.setHttpMethod(normalizeMethod(dto.getHttpMethod()));
        entity.setParamLocation(normalizeParamLocation(dto.getParamLocation()));
        boolean statusOnly = Boolean.TRUE.equals(dto.getStatusOnly());
        entity.setStatusOnly(statusOnly);
        if (dto.getWaitTimeoutSeconds() != null && dto.getWaitTimeoutSeconds() <= 0) {
            throw BizException.badRequest("等待超时需大于 0 秒");
        }
        if (dto.getPollIntervalSeconds() != null && dto.getPollIntervalSeconds() <= 0) {
            throw BizException.badRequest("轮询间隔需大于 0 秒");
        }
        entity.setWaitTimeoutSeconds(dto.getWaitTimeoutSeconds());
        entity.setPollIntervalSeconds(dto.getPollIntervalSeconds());
        List<CollectionServiceActionDTO.ParamDef> params = validateParams(dto.getParams());
        List<CollectionServiceActionDTO.ResultTableDef> tables = statusOnly
                ? List.of() : validateResultTables(dto.getResultTables());
        entity.setParamsJson(writeJson(params));
        entity.setResultTablesJson(writeJson(tables));
        entity.setStatus(normalizeStatus(dto.getStatus()));
        entity.setSortNo(dto.getSortNo() == null ? 0 : dto.getSortNo());
    }

    private List<CollectionServiceActionDTO.ParamDef> validateParams(List<CollectionServiceActionDTO.ParamDef> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<CollectionServiceActionDTO.ParamDef> out = new ArrayList<>();
        Set<String> names = new java.util.HashSet<>();
        for (CollectionServiceActionDTO.ParamDef p : raw) {
            if (p == null) {
                continue;
            }
            String name = trimToNull(p.getName());
            if (!StringUtils.hasText(name)) {
                continue;
            }
            if (!name.matches(NAME_PATTERN)) {
                throw BizException.badRequest("参数名不合法（仅允许字母、数字、下划线且不以数字开头）：" + name);
            }
            if (!names.add(name)) {
                throw BizException.badRequest("参数名重复：" + name);
            }
            p.setName(name);
            p.setLabel(StringUtils.hasText(p.getLabel()) ? p.getLabel().trim() : name);
            p.setType(StringUtils.hasText(p.getType()) ? p.getType().trim() : "text");
            p.setRequired(Boolean.TRUE.equals(p.getRequired()));
            out.add(p);
        }
        return out;
    }

    private List<CollectionServiceActionDTO.ResultTableDef> validateResultTables(List<CollectionServiceActionDTO.ResultTableDef> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<CollectionServiceActionDTO.ResultTableDef> out = new ArrayList<>();
        Set<String> tables = new java.util.HashSet<>();
        for (CollectionServiceActionDTO.ResultTableDef t : raw) {
            if (t == null) {
                continue;
            }
            String table = trimToNull(t.getTable());
            if (!StringUtils.hasText(table)) {
                continue;
            }
            if (!table.matches(TABLE_PATTERN)) {
                throw BizException.badRequest("结果表名不合法：" + table);
            }
            if (!tables.add(table)) {
                throw BizException.badRequest("结果表重复：" + table);
            }
            String column = trimToNull(t.getIncrementalColumn());
            if (column == null) {
                column = "id";
            }
            if (!column.matches(TABLE_PATTERN)) {
                throw BizException.badRequest("增量字段名不合法：" + column);
            }
            t.setTable(table);
            t.setName(StringUtils.hasText(t.getName()) ? t.getName().trim() : table);
            t.setIncrementalColumn(column);
            out.add(t);
        }
        return out;
    }

    private Map<String, Object> serviceView(CollectionServiceEntity e, long actionCount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("serviceId", e.getServiceId());
        m.put("serviceCode", e.getServiceCode());
        m.put("platform", e.getServiceCode());
        m.put("serviceName", e.getServiceName());
        m.put("name", e.getServiceName());
        m.put("description", e.getDescription());
        m.put("status", e.getStatus());
        m.put("sortNo", e.getSortNo());
        m.put("ownerId", e.getOwnerId());
        m.put("actionCount", actionCount);
        m.put("createTime", e.getCreateTime());
        m.put("updateTime", e.getUpdateTime());
        return m;
    }

    private Map<String, Object> actionView(CollectionServiceActionEntity a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("actionId", a.getActionId());
        m.put("serviceId", a.getServiceId());
        m.put("action", a.getActionCode());
        m.put("actionCode", a.getActionCode());
        m.put("name", a.getActionName());
        m.put("actionName", a.getActionName());
        m.put("description", a.getDescription());
        m.put("endpoint", a.getEndpoint());
        m.put("statusPath", a.getStatusPath());
        m.put("httpMethod", normalizeMethod(a.getHttpMethod()));
        m.put("method", normalizeMethod(a.getHttpMethod()));
        m.put("paramLocation", normalizeParamLocation(a.getParamLocation()));
        m.put("statusOnly", Boolean.TRUE.equals(a.getStatusOnly()));
        m.put("waitTimeoutSeconds", a.getWaitTimeoutSeconds());
        m.put("pollIntervalSeconds", a.getPollIntervalSeconds());
        m.put("params", parseParamsRaw(a.getParamsJson()));
        m.put("resultTables", parseResultTablesRaw(a.getResultTablesJson()));
        m.put("status", a.getStatus());
        m.put("sortNo", a.getSortNo());
        m.put("createTime", a.getCreateTime());
        m.put("updateTime", a.getUpdateTime());
        return m;
    }

    private Map<String, Object> actionCatalogView(CollectionServiceActionEntity a) {
        Map<String, Object> m = actionView(a);
        // 兼容前端旧字段（action/name/method）
        return m;
    }

    private CollectionServiceEntity requireService(String serviceId) {
        CollectionServiceEntity entity = serviceMapper.selectById(serviceId);
        if (entity == null) {
            throw BizException.notFound("数据服务不存在：" + serviceId);
        }
        return entity;
    }

    private CollectionServiceActionEntity requireAction(String actionId) {
        CollectionServiceActionEntity entity = actionMapper.selectById(actionId);
        if (entity == null) {
            throw BizException.notFound("数据服务功能不存在：" + actionId);
        }
        return entity;
    }

    private List<DataSourceEntity> referencingSources(String serviceId, String actionId) {
        List<DataSourceEntity> sources = sourceMapper.selectList(
                new LambdaQueryWrapper<DataSourceEntity>().eq(DataSourceEntity::getSourceType, "SERVICE"));
        List<DataSourceEntity> refs = new ArrayList<>();
        for (DataSourceEntity source : sources) {
            Map<String, Object> cfg;
            try {
                cfg = configCodec.parse(source.getConnConfig());
            } catch (Exception e) {
                continue;
            }
            if (cfg == null) {
                continue;
            }
            if (serviceId != null && serviceId.equals(str(cfg.get("serviceId")))) {
                refs.add(source);
            } else if (actionId != null && actionId.equals(str(cfg.get("actionId")))) {
                refs.add(source);
            }
        }
        return refs;
    }

    private String sourceNames(List<DataSourceEntity> refs) {
        return refs.stream().map(DataSourceEntity::getSourceName).limit(5).collect(Collectors.joining("、"));
    }

    private List<CollectionServiceActionDTO.ParamDef> parseParams(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<CollectionServiceActionDTO.ParamDef>>() {});
        } catch (Exception e) {
            log.warn("解析数据服务功能参数定义失败：{}", e.getMessage());
            return List.of();
        }
    }

    private List<CollectionServiceActionDTO.ResultTableDef> parseResultTables(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<CollectionServiceActionDTO.ResultTableDef>>() {});
        } catch (Exception e) {
            log.warn("解析数据服务功能结果表定义失败：{}", e.getMessage());
            return List.of();
        }
    }

    private Object parseParamsRaw(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private Object parseResultTablesRaw(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? List.of() : value);
        } catch (Exception e) {
            throw BizException.badRequest("配置序列化失败：" + e.getMessage());
        }
    }

    static String normalizeMethod(String raw) {
        String method = StringUtils.hasText(raw) ? raw.trim().toUpperCase(Locale.ROOT) : "GET";
        if (!ALLOWED_METHODS.contains(method)) {
            throw BizException.badRequest("不支持的请求方式：" + raw + "（支持 GET/POST/PUT/PATCH/DELETE）");
        }
        return method;
    }

    static String normalizeParamLocation(String raw) {
        String location = StringUtils.hasText(raw) ? raw.trim().toUpperCase(Locale.ROOT) : "QUERY";
        if (!ALLOWED_LOCATIONS.contains(location)) {
            throw BizException.badRequest("不支持的参数位置：" + raw + "（支持 QUERY/BODY）");
        }
        return location;
    }

    private String normalizeCode(String raw, String label) {
        String code = requireText(raw, label);
        if (!code.matches(CODE_PATTERN)) {
            throw BizException.badRequest(label + "仅支持字母、数字、下划线、点、斜杠与短横线：" + code);
        }
        return code;
    }

    private String requireText(String raw, String label) {
        if (!StringUtils.hasText(raw)) {
            throw BizException.badRequest(label + "不能为空");
        }
        return raw.trim();
    }

    private String normalizeStatus(String raw) {
        return "停用".equals(raw) ? "停用" : "启用";
    }

    private String trimToNull(String raw) {
        return StringUtils.hasText(raw) ? raw.trim() : null;
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    public record ActionRuntime(
            String actionId,
            String serviceId,
            String serviceCode,
            String serviceName,
            String actionCode,
            String actionName,
            String endpoint,
            String statusPath,
            String httpMethod,
            String paramLocation,
            boolean statusOnly,
            Integer waitTimeoutSeconds,
            Integer pollIntervalSeconds,
            List<CollectionServiceActionDTO.ParamDef> params,
            List<CollectionServiceActionDTO.ResultTableDef> resultTables) {
    }
}
