package com.company.sdp.module.m2source.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.common.PageResult;
import com.company.sdp.integration.datasource.SourceAdapter;
import com.company.sdp.integration.datasource.SourceAdapterFactory;
import com.company.sdp.integration.datasource.SourceTypeRegistry;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m1demand.api.DemandApi;
import com.company.sdp.module.m2credential.application.CredentialService;
import com.company.sdp.module.m2source.dto.SourceDTO;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m2source.entity.SourceHealthProbe;
import com.company.sdp.module.m2source.infrastructure.SourceConfigCodec;
import com.company.sdp.module.m2source.mapper.SourceHealthProbeMapper;
import com.company.sdp.module.m2source.mapper.SourceMapper;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import com.company.sdp.security.SecurityUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * M2：数据源注册 / 凭据加密 / 连通性测试 / 授权登记 / 频率约束。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SourceAppService {

    private final CollectionServiceCatalogService collectionServiceCatalogService;
    private final CollectionServiceNodeService collectionServiceNodeService;

    /** FR-08 Robots 遵从：平台采集器标识（匹配 robots.txt 的 User-agent 分组） */
    private static final String ROBOTS_AGENT = "sdp-collector";
    /** robots.txt 正文读取上限，避免异常大响应 */
    private static final int ROBOTS_MAX_BYTES = 64 * 1024;

    private final SourceMapper sourceMapper;
    private final SourceHealthProbeMapper probeMapper;
    private final SourceAdapterFactory adapterFactory;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final DemandApi demandApi;
    private final UserMapper userMapper;
    private final SourceTypeRegistry typeRegistry;
    private final CredentialService credentialService;
    private final SourceConfigCodec configCodec;
    private final SourceConfigResolver configResolver;
    private final com.company.sdp.integration.datasource.ParamTemplateResolver templateResolver;

    private final HttpClient robotsClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public PageResult<DataSourceEntity> page(long page, long pageSize, String keyword, String sourceType) {
        Page<DataSourceEntity> p = sourceMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<DataSourceEntity>()
                        .and(StringUtils.hasText(keyword), w -> w
                                .like(DataSourceEntity::getSourceName, keyword)
                                .or().like(DataSourceEntity::getSourceId, keyword))
                        .eq(StringUtils.hasText(sourceType), DataSourceEntity::getSourceType, sourceType)
                        .orderByDesc(DataSourceEntity::getCreateTime));
        p.getRecords().forEach(this::mask);
        fillOwnerNames(p.getRecords());
        return PageResult.of(p);
    }

    public DataSourceEntity get(String id) {
        DataSourceEntity entity = require(id);
        mask(entity);
        fillOwnerNames(List.of(entity));
        return entity;
    }

    /** 按 ID 查找数据源（不存在返回 null，不脱敏；供内部接口收口使用）。 */
    public DataSourceEntity find(String id) {
        return StringUtils.hasText(id) ? sourceMapper.selectById(id) : null;
    }

    /** 业务变量定义：类型注册表 variables + 数据源 default_config.variables 合并。 */
    public List<com.company.sdp.integration.datasource.ParamTemplateResolver.VariableDef> variableDefsOf(DataSourceEntity entity) {
        SourceTypeRegistry.SourceTypeDef def = typeRegistry.find(entity.getSourceType());
        List<SourceTypeRegistry.VariableDef> typeVars = def == null ? List.of() : def.variables();
        Map<String, Object> defaults = StringUtils.hasText(entity.getDefaultConfig())
                ? configCodec.decrypt(entity.getDefaultConfig()) : Map.of();
        return templateResolver.mergeDefs(typeVars, defaults.get("variables"));
    }

    /** 列表/详情展示：按 ownerId 填充创建人姓名（无对应用户时回退 ownerId）。 */
    private void fillOwnerNames(List<DataSourceEntity> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        Set<String> ids = list.stream().map(DataSourceEntity::getOwnerId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Map<String, String> names = new LinkedHashMap<>();
        for (SysUser u : userMapper.selectBatchIds(new HashSet<>(ids))) {
            names.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername());
        }
        for (DataSourceEntity e : list) {
            e.setOwnerName(names.getOrDefault(e.getOwnerId(), e.getOwnerId()));
        }
    }

    public List<SourceHealthProbe> probes(String id) {
        return probeMapper.selectList(new LambdaQueryWrapper<SourceHealthProbe>()
                .eq(SourceHealthProbe::getSourceId, id)
                .orderByDesc(SourceHealthProbe::getProbeTime)
                .last("limit 20"));
    }

    @Transactional
    public DataSourceEntity create(SourceDTO dto) {
        validate(dto);
        DataSourceEntity entity = new DataSourceEntity();
        entity.setSourceId(Ids.sourceId());
        apply(entity, dto);
        entity.setHealthStatus("未知");
        entity.setOwnerId(SecurityUtils.userId());
        sourceMapper.insert(entity);
        auditService.record("source", "create", entity.getSourceId(), "注册数据源：" + dto.getSourceName());
        mask(entity);
        return entity;
    }

    @Transactional
    public DataSourceEntity update(String id, SourceDTO dto) {
        DataSourceEntity entity = require(id);
        SecurityUtils.assertOwnerOrAdmin(entity.getOwnerId(), "仅可编辑本人创建的数据源");
        validate(dto);
        apply(entity, dto);
        sourceMapper.updateById(entity);
        auditService.record("source", "update", id, "更新数据源：" + dto.getSourceName());
        mask(entity);
        return entity;
    }

    @Transactional
    public void delete(String id) {
        DataSourceEntity entity = require(id);
        SecurityUtils.assertOwnerOrAdmin(entity.getOwnerId(), "仅可删除本人创建的数据源");
        if (demandApi.isSourceBound(id)) {
            throw BizException.conflict("数据源已被需求关联，请先更换需求的数据源后再删除");
        }
        sourceMapper.deleteById(id);
        auditService.record("source", "delete", id, "删除数据源");
    }

    @Transactional
    public Map<String, Object> test(String id) {
        return test(id, null);
    }

    /**
     * 连通性测试：
     * bindingParams 为空时执行连接探测（旧行为）；
     * bindingParams 非空时按绑定参数 + 变量模板解析后执行带参试运行（校验变量与模板注入防护）。
     */
    @Transactional
    public Map<String, Object> test(String id, Map<String, Object> bindingParams) {
        DataSourceEntity entity = require(id);
        SecurityUtils.assertOwnerOrAdmin(entity.getOwnerId(), "仅可测试本人创建的数据源");
        boolean bindingMode = bindingParams != null && !bindingParams.isEmpty();
        SourceAdapter.ProbeResult result;
        try {
            Map<String, Object> config;
            if (bindingMode) {
                typeRegistry.validateBindingConfig(entity.getSourceType(), bindingParams);
                templateResolver.validateValues(variableDefsOf(entity), bindingParams.get("variables"));
                Map<String, Object> merged = configResolver.resolve(entity, bindingParams);
                Map<String, String> businessVars = templateResolver.resolveVariableValues(
                        variableDefsOf(entity), bindingParams.get("variables"));
                Map<String, String> systemVars = templateResolver.systemVars(
                        null, null, null, null, 1, null);
                config = templateResolver.resolveConfig(entity.getSourceType(), merged, businessVars, systemVars);
            } else {
                config = configResolver.resolve(entity);
            }
            result = adapterFactory.get(entity.getSourceType()).probe(config);
        } catch (Exception e) {
            result = new SourceAdapter.ProbeResult(false, 0, e.getMessage());
        }
        SourceHealthProbe probe = new SourceHealthProbe();
        probe.setSourceId(id);
        probe.setProbeTime(LocalDateTime.now());
        probe.setStatus(result.ok() ? "正常" : "异常");
        probe.setLatencyMs((int) result.latencyMs());
        probe.setMessage(truncate(result.message(), 480));
        probeMapper.insert(probe);

        DataSourceEntity update = new DataSourceEntity();
        update.setSourceId(id);
        update.setHealthStatus(probe.getStatus());
        update.setLastProbeTime(probe.getProbeTime());
        sourceMapper.updateById(update);
        auditService.record("source", "probe", id, "连通性测试：" + probe.getStatus()
                + (bindingMode ? "（带绑定参数试运行）" : ""));
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("ok", result.ok());
        vo.put("latencyMs", result.latencyMs());
        vo.put("message", result.message());
        vo.put("healthStatus", probe.getStatus());
        vo.put("mode", bindingMode ? "binding_test" : "probe");
        return vo;
    }

    /**
     * FR-08 Robots 遵从：抓取网页类数据源目标站点的 robots.txt，判定采集路径是否被禁止并留存结果。
     * 非网页类数据源（数据库 / 文件 / 数据服务 / 自动化脚本）记为「不适用」；获取失败记为「未校验」，
     * 执行前仅「禁止」会阻断采集。
     */
    @Transactional
    public Map<String, Object> checkRobots(String id) {
        DataSourceEntity entity = require(id);
        SecurityUtils.assertOwnerOrAdmin(entity.getOwnerId(), "仅可校验本人创建的数据源");
        Map<String, Object> config;
        try {
            config = configResolver.resolve(entity);
        } catch (Exception e) {
            // Robots 判定只依赖目标地址；凭证异常时不阻断 URL 校验
            config = configCodec.decrypt(entity.getConnConfig());
        }
        String target = resolveHttpTarget(entity.getSourceType(), config);
        LocalDateTime now = LocalDateTime.now();
        String robotsUrl = null;
        String result;
        String detail;
        if (target == null) {
            result = "不适用";
            detail = "非网页类数据源（" + entity.getSourceType() + "），无需 Robots 校验";
        } else {
            robotsUrl = robotsUrlOf(target);
            if (robotsUrl == null) {
                result = "不适用";
                detail = "采集地址不是 http/https 网页地址，无需 Robots 校验：" + truncate(target, 120);
            } else {
                try {
                    RobotsResponse resp = fetchRobots(robotsUrl);
                    if (resp.status() == 404 || resp.status() == 410) {
                        result = "允许";
                        detail = "站点未发布 robots.txt（HTTP " + resp.status() + "），按允许处理；采集地址 "
                                + truncate(target, 120);
                    } else if (resp.status() >= 200 && resp.status() < 300) {
                        Verdict verdict = evaluate(resp.body(), target);
                        result = verdict.allowed() ? "允许" : "禁止";
                        detail = verdict.detail();
                    } else {
                        result = "未校验";
                        detail = "robots.txt 返回 HTTP " + resp.status() + "，无法判定；采集地址 " + truncate(target, 120);
                    }
                } catch (Exception e) {
                    result = "未校验";
                    detail = "robots.txt 获取失败：" + truncate(e.getMessage(), 200);
                }
            }
        }
        sourceMapper.update(null, new LambdaUpdateWrapper<DataSourceEntity>()
                .eq(DataSourceEntity::getSourceId, id)
                .set(DataSourceEntity::getRobotsUrl, robotsUrl)
                .set(DataSourceEntity::getRobotsResult, result)
                .set(DataSourceEntity::getRobotsDetail, truncate(detail, 500))
                .set(DataSourceEntity::getRobotsCheckedTime, now)
                .set(DataSourceEntity::getUpdateTime, now));
        auditService.record("source", "robots_check", id, "Robots 校验：" + result + "，" + truncate(detail, 200));
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("sourceId", id);
        vo.put("targetUrl", target);
        vo.put("robotsUrl", robotsUrl);
        vo.put("result", result);
        vo.put("detail", detail);
        vo.put("checkedTime", now);
        return vo;
    }

    /** 网页类数据源（API）的实际抓取地址；其他类型返回 null。 */
    private String resolveHttpTarget(String sourceType, Map<String, Object> config) {
        if (!"API".equals(sourceType)) {
            return null;
        }
        Object raw = config.get("url");
        String url = raw == null ? null : String.valueOf(raw).trim();
        if (!StringUtils.hasText(url) || "null".equals(url)) {
            return null;
        }
        if (url.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
            return url;
        }
        Object base = config.get("baseUrl");
        String prefix = base == null ? null : String.valueOf(base).trim();
        if (StringUtils.hasText(prefix) && !"null".equals(prefix)) {
            String left = prefix.endsWith("/") ? prefix.substring(0, prefix.length() - 1) : prefix;
            String right = url.startsWith("/") ? url : "/" + url;
            return left + right;
        }
        return null;
    }

    /** 由采集地址推导同站点 robots.txt 地址（仅 http/https）。 */
    private String robotsUrlOf(String target) {
        try {
            URI uri = URI.create(target);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) {
                return null;
            }
            String lower = scheme.toLowerCase(Locale.ROOT);
            if (!"http".equals(lower) && !"https".equals(lower)) {
                return null;
            }
            StringBuilder sb = new StringBuilder(lower).append("://").append(host);
            if (uri.getPort() > 0) {
                sb.append(':').append(uri.getPort());
            }
            return sb.append("/robots.txt").toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** 拉取 robots.txt：超时 3 秒，正文最多 64KB。 */
    private RobotsResponse fetchRobots(String robotsUrl) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(robotsUrl))
                .timeout(Duration.ofSeconds(3))
                .header("User-Agent", "SDP-Collector/1.0")
                .header("Accept", "text/plain")
                .GET()
                .build();
        HttpResponse<InputStream> resp = robotsClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = resp.body()) {
            byte[] buf = in.readNBytes(ROBOTS_MAX_BYTES);
            return new RobotsResponse(resp.statusCode(), new String(buf, StandardCharsets.UTF_8));
        }
    }

    /**
     * 按 robots.txt 判定目标路径：优先本平台 UA 分组，否则通配 * 分组；
     * 最长匹配优先，同长度 Allow 优先。
     */
    private Verdict evaluate(String body, String target) {
        URI uri = URI.create(target);
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) {
            path = path + "?" + uri.getRawQuery();
        }
        Map<String, List<RobotsRule>> rulesByAgent = new LinkedHashMap<>();
        Map<String, String> delayByAgent = new LinkedHashMap<>();
        List<String> currentAgents = new ArrayList<>();
        boolean groupHasRules = false;
        for (String rawLine : body.split("\\r?\\n")) {
            String line = rawLine;
            int hash = line.indexOf('#');
            if (hash >= 0) {
                line = line.substring(0, hash);
            }
            line = line.trim();
            int colon = line.indexOf(':');
            if (line.isEmpty() || colon < 0) {
                continue;
            }
            String field = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            switch (field) {
                case "user-agent" -> {
                    if (groupHasRules) {
                        currentAgents = new ArrayList<>();
                        groupHasRules = false;
                    }
                    currentAgents.add(value.toLowerCase(Locale.ROOT));
                }
                case "allow", "disallow" -> {
                    groupHasRules = true;
                    for (String agent : currentAgents) {
                        rulesByAgent.computeIfAbsent(agent, k -> new ArrayList<>())
                                .add(new RobotsRule(value, "allow".equals(field)));
                    }
                }
                case "crawl-delay" -> {
                    for (String agent : currentAgents) {
                        delayByAgent.put(agent, value);
                    }
                }
                default -> {
                }
            }
        }
        String agent = rulesByAgent.containsKey(ROBOTS_AGENT) ? ROBOTS_AGENT : "*";
        List<RobotsRule> rules = rulesByAgent.getOrDefault(agent, List.of());
        RobotsRule best = null;
        for (RobotsRule rule : rules) {
            if (!matches(rule.path(), path)) {
                continue;
            }
            if (best == null || rule.path().length() > best.path().length()
                    || (rule.path().length() == best.path().length() && rule.allow())) {
                best = rule;
            }
        }
        boolean allowed = best == null || best.allow();
        StringBuilder detail = new StringBuilder();
        if (best == null) {
            detail.append("未命中限制规则");
        } else {
            detail.append(best.allow() ? "命中 Allow 规则「" : "命中 Disallow 规则「")
                    .append(best.path()).append("」");
        }
        detail.append("（User-agent: ").append(agent).append("），采集路径 ").append(truncate(path, 120));
        String delay = delayByAgent.get(agent);
        if (StringUtils.hasText(delay)) {
            detail.append("，Crawl-delay=").append(delay);
        }
        return new Verdict(allowed, detail.toString());
    }

    /** robots 路径匹配：支持 * 通配与 $ 结尾锚定，其余按前缀匹配。 */
    private boolean matches(String pattern, String path) {
        if (!StringUtils.hasText(pattern)) {
            return false;
        }
        boolean endAnchor = pattern.endsWith("$");
        String raw = endAnchor ? pattern.substring(0, pattern.length() - 1) : pattern;
        StringBuilder regex = new StringBuilder("^");
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '*') {
                regex.append(".*");
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        if (endAnchor) {
            regex.append('$');
        }
        return Pattern.compile(regex.toString()).matcher(path).find();
    }

    private record RobotsResponse(int status, String body) {
    }

    private record RobotsRule(String path, boolean allow) {
    }

    private record Verdict(boolean allowed, String detail) {
    }

    /** 内部使用：解密后的连接配置（禁止对外返回）；兼容旧内联凭据与嵌套 headers。 */
    public Map<String, Object> decryptConfig(String connConfigJson) {
        return configCodec.decrypt(connConfigJson);
    }

    /** 数据源类型契约：连接/凭证/采集参数/变量/能力 + 当前默认采集参数与凭证摘要。 */
    public Map<String, Object> schema(String id) {
        DataSourceEntity entity = require(id);
        SourceTypeRegistry.SourceTypeDef def = typeRegistry.require(entity.getSourceType());
        Map<String, Object> out = new LinkedHashMap<>(typeRegistry.toView(def));
        out.put("sourceId", entity.getSourceId());
        out.put("sourceName", entity.getSourceName());
        out.put("sourceType", entity.getSourceType());
        out.put("credentialRef", entity.getCredentialRef());
        out.put("credentialSummary", StringUtils.hasText(entity.getCredentialRef())
                ? safeCredentialSummary(entity.getCredentialRef()) : null);
        out.put("defaultConfig", configCodec.mask(entity.getDefaultConfig()));
        out.put("variables", variableDefsOf(entity));
        out.put("configVersion", entity.getConfigVersion());
        return out;
    }

    public DataSourceEntity require(String id) {
        DataSourceEntity entity = sourceMapper.selectById(id);
        if (entity == null) {
            throw BizException.notFound("数据源不存在：" + id);
        }
        return entity;
    }

    private void validate(SourceDTO dto) {
        if (!adapterFactory.supports(dto.getSourceType())) {
            throw BizException.badRequest("暂不支持的数据源类型：" + dto.getSourceType());
        }
        SourceTypeRegistry.SourceTypeDef typeDef = typeRegistry.require(dto.getSourceType());
        Map<String, Object> config = asConfig(dto.getConnConfig());
        Map<String, Object> defaults = optionalConfig(dto.getDefaultConfig());
        if (!defaults.isEmpty()) {
            typeRegistry.validateBindingConfig(typeDef.type(), defaults);
            if (defaults.containsKey("variables")) {
                templateResolver.validateDefs(templateResolver.parseDefs(defaults.get("variables")));
            }
        }
        if (StringUtils.hasText(dto.getCredentialRef())) {
            credentialService.requireBindable(dto.getCredentialRef().trim(), typeDef.credentialAuthTypes());
        }
        // 校验视图：采集参数默认层 + 连接层（连接层优先）
        Map<String, Object> merged = new LinkedHashMap<>(defaults);
        merged.putAll(config);
        switch (typeDef.type()) {
            case "FILE" -> {
                String rootPath = firstText(config.get("rootPath"), config.get("path"), defaults.get("rootPath"));
                if (!StringUtils.hasText(rootPath)) {
                    throw BizException.badRequest("文件数据源需配置本地目录地址 rootPath（兼容 path）");
                }
                Path dir = Paths.get(rootPath.trim());
                if (!Files.exists(dir)) {
                    throw BizException.badRequest("本地目录不存在：" + rootPath);
                }
                if (!Files.isDirectory(dir)) {
                    throw BizException.badRequest("本地目录地址需为文件夹：" + rootPath);
                }
                if (!Files.isReadable(dir)) {
                    throw BizException.badRequest("本地目录不可读：" + rootPath);
                }
            }
            case "SERVICE" -> {
                String nodeModeRaw = firstText(config.get("nodeMode"), defaults.get("nodeMode"));
                String baseUrl = firstText(config.get("baseUrl"), defaults.get("baseUrl"));
                String nodeMode = StringUtils.hasText(nodeModeRaw)
                        ? nodeModeRaw.trim().toUpperCase(Locale.ROOT) : "";
                if (StringUtils.hasText(nodeMode) && !"AUTO".equals(nodeMode) && !"FIXED".equals(nodeMode)) {
                    throw BizException.badRequest("不支持的节点选择模式：" + nodeModeRaw + "（支持 AUTO/FIXED）");
                }
                if ("FIXED".equals(nodeMode) && !StringUtils.hasText(baseUrl)) {
                    throw BizException.badRequest("固定节点模式需配置采集服务地址 baseUrl");
                }
                if (StringUtils.hasText(baseUrl)
                        && !baseUrl.trim().matches("(?i)^https?://[^\\s/]+.*$")) {
                    throw BizException.badRequest("采集服务地址需以 http:// 或 https:// 开头");
                }
                if (!"FIXED".equals(nodeMode) && !StringUtils.hasText(baseUrl)
                        && !collectionServiceNodeService.hasAvailableNode()) {
                    throw BizException.badRequest("数据服务未配置可用采集服务节点，请先在「数据服务管理 → 服务节点」中配置或指定采集服务地址");
                }
                String actionId = firstText(config.get("actionId"), defaults.get("actionId"));
                String serviceId = firstText(config.get("serviceId"), defaults.get("serviceId"));
                if (StringUtils.hasText(actionId)) {
                    CollectionServiceCatalogService.ActionRuntime runtime =
                            collectionServiceCatalogService.requireRuntimeAction(actionId.trim());
                    if (StringUtils.hasText(serviceId) && !serviceId.trim().equals(runtime.serviceId())) {
                        throw BizException.badRequest("数据服务与所选服务功能不匹配");
                    }
                } else if (!StringUtils.hasText(str(merged.get("endpoint")))) {
                    throw BizException.badRequest("数据服务需选择数据服务功能或配置采集接口 endpoint");
                }
                String resultTable = str(merged.get("resultTable"));
                if (StringUtils.hasText(resultTable) && !resultTable.trim().matches("[A-Za-z0-9_]+")) {
                    throw BizException.badRequest("结果表名不合法：" + resultTable);
                }
                String incrementalColumn = str(merged.get("incrementalColumn"));
                if (StringUtils.hasText(incrementalColumn) && !incrementalColumn.trim().matches("[A-Za-z0-9_]+")) {
                    throw BizException.badRequest("增量字段名不合法：" + incrementalColumn);
                }
                Object resultTables = merged.get("resultTables");
                if (resultTables instanceof List<?> list) {
                    for (Object item : list) {
                        String table;
                        String column;
                        if (item instanceof Map<?, ?> m) {
                            table = str(m.get("table"));
                            column = str(m.get("incrementalColumn"));
                        } else {
                            table = str(item);
                            column = null;
                        }
                        if (StringUtils.hasText(table) && !table.trim().matches("[A-Za-z0-9_]+")) {
                            throw BizException.badRequest("结果表名不合法：" + table);
                        }
                        if (StringUtils.hasText(column) && !column.trim().matches("[A-Za-z0-9_]+")) {
                            throw BizException.badRequest("增量字段名不合法：" + column);
                        }
                    }
                }
            }
            default -> {
            }
        }
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private String firstText(Object... values) {
        for (Object v : values) {
            String s = str(v);
            if (StringUtils.hasText(s) && !"null".equals(s)) {
                return s;
            }
        }
        return null;
    }

    private void apply(DataSourceEntity entity, SourceDTO dto) {
        entity.setSourceName(dto.getSourceName());
        entity.setSourceType(dto.getSourceType());
        // 注册表单已取消授权依据字段；兼容历史表结构 auth_basis NOT NULL，无值时写入空串
        if (entity.getAuthBasis() == null) {
            entity.setAuthBasis("");
        }
        entity.setRateLimit(dto.getRateLimit());
        entity.setMinInterval(dto.getMinInterval());
        entity.setStatus(StringUtils.hasText(dto.getStatus()) ? dto.getStatus() : "启用");

        String credentialRef = StringUtils.hasText(dto.getCredentialRef()) ? dto.getCredentialRef().trim() : null;
        entity.setCredentialRef(credentialRef);

        // 连接层：兼容旧内联凭据加密；回传 ****** 表示未修改（沿用旧密文）；绑定凭证后剥离内联凭据
        Map<String, Object> existingConn = configCodec.parse(entity.getConnConfig());
        Map<String, Object> config = asConfig(dto.getConnConfig());
        if (credentialRef != null) {
            stripInlineSecrets(config);
        }
        entity.setConnConfig(configCodec.encryptMerging(config, existingConn));

        // 默认采集参数层：null 表示不改动，空对象表示清空
        if (dto.getDefaultConfig() == null) {
            entity.setDefaultConfig(entity.getDefaultConfig());
        } else {
            Map<String, Object> existingDefaults = configCodec.parse(entity.getDefaultConfig());
            Map<String, Object> defaults = optionalConfig(dto.getDefaultConfig());
            entity.setDefaultConfig(defaults.isEmpty() ? null
                    : configCodec.encryptMerging(defaults, existingDefaults));
        }
        entity.setConfigVersion(entity.getConfigVersion() == null ? 1 : entity.getConfigVersion() + 1);
    }

    /** 绑定独立凭证后清理连接配置中的内联敏感字段（顶层密钥与敏感请求头）。 */
    private void stripInlineSecrets(Map<String, Object> config) {
        for (String key : SourceConfigCodec.SECRET_KEYS) {
            config.remove(key);
        }
        Object rawHeaders = config.get("headers");
        if (rawHeaders instanceof Map<?, ?> headers) {
            Map<String, Object> kept = new LinkedHashMap<>();
            headers.forEach((k, v) -> {
                String name = String.valueOf(k);
                if (!SourceConfigCodec.isSensitiveHeader(name)) {
                    kept.put(name, v);
                }
            });
            if (kept.isEmpty()) {
                config.remove("headers");
            } else {
                config.put("headers", kept);
            }
        }
    }

    /** 连接配置兼容处理：Map 直接用；JSON 字符串先反序列化（前端编辑/外部调用）。 */
    private Map<String, Object> asConfig(Object raw) {
        if (raw == null) {
            throw BizException.badRequest("连接配置不能为空");
        }
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), v));
            return out;
        }
        if (raw instanceof String s) {
            if (!StringUtils.hasText(s)) {
                throw BizException.badRequest("连接配置不能为空");
            }
            try {
                return objectMapper.readValue(s, new TypeReference<LinkedHashMap<String, Object>>() {
                });
            } catch (Exception e) {
                throw BizException.badRequest("连接配置不是合法的 JSON 对象");
            }
        }
        throw BizException.badRequest("连接配置必须是 JSON 对象");
    }

    /** 可选配置（defaultConfig）：null / 空白视为未配置；支持 Map 或 JSON 字符串。 */
    private Map<String, Object> optionalConfig(Object raw) {
        if (raw == null) {
            return new LinkedHashMap<>();
        }
        if (raw instanceof String s && !StringUtils.hasText(s)) {
            return new LinkedHashMap<>();
        }
        if (raw instanceof Map<?, ?> map && map.isEmpty()) {
            return new LinkedHashMap<>();
        }
        return asConfig(raw);
    }

    private void mask(DataSourceEntity entity) {
        entity.setConnConfig(configCodec.write(configCodec.mask(configCodec.parse(entity.getConnConfig()))));
        if (StringUtils.hasText(entity.getDefaultConfig())) {
            entity.setDefaultConfig(configCodec.write(configCodec.mask(configCodec.parse(entity.getDefaultConfig()))));
        }
        if (StringUtils.hasText(entity.getCredentialRef())) {
            entity.setCredentialSummary(safeCredentialSummary(entity.getCredentialRef()));
        }
    }

    private Map<String, Object> safeCredentialSummary(String credentialId) {
        try {
            return credentialService.summary(credentialId);
        } catch (Exception e) {
            return null;
        }
    }

    private String truncate(String s, int len) {
        return s == null || s.length() <= len ? s : s.substring(0, len);
    }
}
