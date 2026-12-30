package com.company.sdp.module.m2source.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m2source.dto.CollectionServiceNodeDTO;
import com.company.sdp.module.m2source.entity.CollectionServiceNodeEntity;
import com.company.sdp.module.m2source.mapper.CollectionServiceNodeMapper;
import com.company.sdp.security.SecurityUtils;
import com.company.sdp.security.UserPrincipal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 采集服务节点池：同构多实例（每个地址功能相同）的地址管理、定时健康探测与加权轮询选择。
 * 节点池为空时回退到 sdp.collection-service.base-url 作为默认节点，保证存量部署可直接升级。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CollectionServiceNodeService {

    private static final String STATUS_ENABLED = "启用";
    private static final String STATUS_DISABLED = "停用";

    private final CollectionServiceNodeMapper nodeMapper;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    @Value("${sdp.collection-service.base-url:http://127.0.0.1:5600}")
    private String defaultBaseUrl;

    @Value("${sdp.collection-service.node.probe-path:/service/status/data/status}")
    private String probePath;

    @Value("${sdp.collection-service.node.probe-timeout-seconds:5}")
    private long probeTimeoutSeconds;

    private final HttpClient probeClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    private final AtomicInteger roundRobin = new AtomicInteger(0);

    public List<Map<String, Object>> listNodes() {
        List<CollectionServiceNodeEntity> nodes = nodeMapper.selectList(
                new LambdaQueryWrapper<CollectionServiceNodeEntity>()
                        .orderByAsc(CollectionServiceNodeEntity::getSortNo)
                        .orderByAsc(CollectionServiceNodeEntity::getCreateTime));
        List<Map<String, Object>> out = new ArrayList<>();
        for (CollectionServiceNodeEntity node : nodes) {
            out.add(nodeView(node));
        }
        return out;
    }

    public boolean hasAvailableNode() {
        Long enabled = nodeMapper.selectCount(new LambdaQueryWrapper<CollectionServiceNodeEntity>()
                .eq(CollectionServiceNodeEntity::getStatus, STATUS_ENABLED));
        if (enabled != null && enabled > 0) {
            return true;
        }
        return normalizeBaseUrlQuiet(defaultBaseUrl) != null;
    }

    @Transactional
    public Map<String, Object> createNode(CollectionServiceNodeDTO dto) {
        String name = requireText(dto.getNodeName(), "节点名称");
        String baseUrl = normalizeBaseUrl(dto.getBaseUrl());
        ensureUniqueUrl(baseUrl, null);
        CollectionServiceNodeEntity entity = new CollectionServiceNodeEntity();
        entity.setNodeId(Ids.id("NODE"));
        entity.setNodeName(name);
        entity.setBaseUrl(baseUrl);
        entity.setWeight(normalizeWeight(dto.getWeight()));
        entity.setStatus(normalizeStatus(dto.getStatus()));
        entity.setSortNo(dto.getSortNo() == null ? 0 : dto.getSortNo());
        entity.setRemark(trimToNull(dto.getRemark()));
        UserPrincipal principal = SecurityUtils.currentOrNull();
        entity.setOwnerId(principal == null ? null : principal.getUserId());
        LocalDateTime now = LocalDateTime.now();
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        nodeMapper.insert(entity);
        auditService.record("collection-service", "create-node", entity.getNodeId(),
                "新增采集服务节点：" + entity.getNodeName() + "（" + baseUrl + "）");
        return nodeView(entity);
    }

    @Transactional
    public Map<String, Object> updateNode(String nodeId, CollectionServiceNodeDTO dto) {
        CollectionServiceNodeEntity existing = requireNode(nodeId);
        String name = requireText(dto.getNodeName(), "节点名称");
        String baseUrl = normalizeBaseUrl(dto.getBaseUrl());
        ensureUniqueUrl(baseUrl, nodeId);
        boolean urlChanged = !baseUrl.equals(normalizeBaseUrlQuiet(existing.getBaseUrl()));
        String remark = trimToNull(dto.getRemark());
        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<CollectionServiceNodeEntity> update = new LambdaUpdateWrapper<CollectionServiceNodeEntity>()
                .eq(CollectionServiceNodeEntity::getNodeId, nodeId)
                .set(CollectionServiceNodeEntity::getNodeName, name)
                .set(CollectionServiceNodeEntity::getBaseUrl, baseUrl)
                .set(CollectionServiceNodeEntity::getWeight, normalizeWeight(dto.getWeight()))
                .set(CollectionServiceNodeEntity::getStatus, normalizeStatus(dto.getStatus()))
                .set(CollectionServiceNodeEntity::getSortNo, dto.getSortNo() == null ? existing.getSortNo() : dto.getSortNo())
                .set(CollectionServiceNodeEntity::getRemark, remark)
                .set(CollectionServiceNodeEntity::getUpdateTime, now);
        if (urlChanged) {
            // 地址变更后清空历史探测结果，等待下一轮探测
            update.set(CollectionServiceNodeEntity::getLastProbeTime, null)
                    .set(CollectionServiceNodeEntity::getLastProbeOk, null)
                    .set(CollectionServiceNodeEntity::getLastLatencyMs, null)
                    .set(CollectionServiceNodeEntity::getLastError, null);
        }
        nodeMapper.update(null, update);
        auditService.record("collection-service", "update-node", nodeId,
                "更新采集服务节点：" + name + "（" + baseUrl + "）");
        return nodeView(requireNode(nodeId));
    }

    @Transactional
    public void deleteNode(String nodeId) {
        CollectionServiceNodeEntity entity = requireNode(nodeId);
        nodeMapper.deleteById(nodeId);
        auditService.record("collection-service", "delete-node", nodeId,
                "删除采集服务节点：" + entity.getNodeName() + "（" + entity.getBaseUrl() + "）");
    }

    public Map<String, Object> probeNode(String nodeId) {
        return probeAndSave(requireNode(nodeId));
    }

    public List<Map<String, Object>> probeAll() {
        List<CollectionServiceNodeEntity> nodes = nodeMapper.selectList(
                new LambdaQueryWrapper<CollectionServiceNodeEntity>()
                        .eq(CollectionServiceNodeEntity::getStatus, STATUS_ENABLED)
                        .orderByAsc(CollectionServiceNodeEntity::getSortNo)
                        .orderByAsc(CollectionServiceNodeEntity::getCreateTime));
        for (CollectionServiceNodeEntity node : nodes) {
            probeAndSave(node);
        }
        return listNodes();
    }

    /** 定时探测启用节点：更新最近探测时间/结果/耗时/错误，供路由过滤与页面展示。 */
    @Scheduled(initialDelayString = "${sdp.collection-service.node.probe-initial-delay-ms:15000}",
            fixedDelayString = "${sdp.collection-service.node.probe-interval-ms:30000}")
    public void scheduledProbe() {
        try {
            List<CollectionServiceNodeEntity> nodes = nodeMapper.selectList(
                    new LambdaQueryWrapper<CollectionServiceNodeEntity>()
                            .eq(CollectionServiceNodeEntity::getStatus, STATUS_ENABLED));
            for (CollectionServiceNodeEntity node : nodes) {
                try {
                    probeAndSave(node);
                } catch (Exception e) {
                    log.warn("采集服务节点探测失败（{}）：{}", node.getBaseUrl(), e.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("采集服务节点定时探测任务异常：{}", e.getMessage());
        }
    }

    /** 首次启动且节点池为空时，用 sdp.collection-service.base-url 初始化默认节点。 */
    @EventListener(ApplicationReadyEvent.class)
    public void seedDefaultNodeIfEmpty() {
        try {
            Long count = nodeMapper.selectCount(null);
            if (count != null && count > 0) {
                return;
            }
            String baseUrl = normalizeBaseUrlQuiet(defaultBaseUrl);
            if (baseUrl == null) {
                return;
            }
            CollectionServiceNodeEntity entity = new CollectionServiceNodeEntity();
            entity.setNodeId(Ids.id("NODE"));
            entity.setNodeName("默认节点");
            entity.setBaseUrl(baseUrl);
            entity.setWeight(100);
            entity.setStatus(STATUS_ENABLED);
            entity.setSortNo(0);
            entity.setRemark("由 sdp.collection-service.base-url 自动初始化");
            LocalDateTime now = LocalDateTime.now();
            entity.setCreateTime(now);
            entity.setUpdateTime(now);
            nodeMapper.insert(entity);
            log.info("采集服务节点池为空，已按默认地址初始化节点：{}", baseUrl);
        } catch (Exception e) {
            log.warn("初始化默认采集服务节点失败：{}", e.getMessage());
        }
    }

    /**
     * 解析本次请求可用的节点候选（按选择顺序）：
     * - FIXED：仅使用数据源指定的 baseUrl；
     * - AUTO：使用节点池（优先最近探测正常的节点，全部异常时放行启用节点；池为空回退默认地址）；
     * - 未配置模式（存量数据源）：baseUrl 在节点池内视为 AUTO，否则保持固定地址语义。
     */
    public List<NodeCandidate> resolveCandidates(String nodeModeRaw, String baseUrlRaw) {
        String mode = StringUtils.hasText(nodeModeRaw) ? nodeModeRaw.trim().toUpperCase(Locale.ROOT) : "";
        if (!mode.isEmpty() && !"AUTO".equals(mode) && !"FIXED".equals(mode)) {
            throw new IllegalArgumentException("不支持的节点选择模式：" + nodeModeRaw + "（支持 AUTO/FIXED）");
        }
        String explicit = normalizeBaseUrlQuiet(baseUrlRaw);
        if ("FIXED".equals(mode)) {
            if (explicit == null) {
                throw new IllegalArgumentException("固定节点模式缺少采集服务地址 baseUrl");
            }
            return List.of(new NodeCandidate("explicit", "指定节点", explicit, 100, Boolean.TRUE));
        }
        List<CollectionServiceNodeEntity> all = nodeMapper.selectList(
                new LambdaQueryWrapper<CollectionServiceNodeEntity>()
                        .orderByAsc(CollectionServiceNodeEntity::getSortNo)
                        .orderByAsc(CollectionServiceNodeEntity::getCreateTime));
        if (mode.isEmpty() && explicit != null
                && all.stream().noneMatch(n -> explicit.equals(normalizeBaseUrlQuiet(n.getBaseUrl())))) {
            // 存量数据源填写了节点池外的自定义地址：保持固定地址语义
            return List.of(new NodeCandidate("explicit", "指定节点", explicit, 100, Boolean.TRUE));
        }
        List<NodeCandidate> pool = new ArrayList<>();
        for (CollectionServiceNodeEntity entity : all) {
            if (!STATUS_ENABLED.equals(entity.getStatus())) {
                continue;
            }
            String url = normalizeBaseUrlQuiet(entity.getBaseUrl());
            if (url == null) {
                continue;
            }
            pool.add(new NodeCandidate(entity.getNodeId(), entity.getNodeName(), url,
                    entity.getWeight(), entity.getLastProbeOk()));
        }
        if (pool.isEmpty()) {
            String fallback = normalizeBaseUrlQuiet(defaultBaseUrl);
            if (fallback != null) {
                pool.add(new NodeCandidate("default", "默认节点（配置）", fallback, 100, null));
            }
        }
        if (pool.isEmpty()) {
            throw new IllegalArgumentException("没有可用的采集服务节点，请先在「数据服务管理 → 服务节点」中配置并启用节点");
        }
        List<NodeCandidate> healthy = pool.stream()
                .filter(c -> !Boolean.FALSE.equals(c.lastProbeOk()))
                .toList();
        List<NodeCandidate> selected = healthy.isEmpty() ? pool : healthy;
        return weightedOrder(selected, roundRobin.getAndIncrement());
    }

    /** 加权轮询排序：按序号落在权重区间确定首选节点，其余节点保持原顺序作为故障转移候选。 */
    static List<NodeCandidate> weightedOrder(List<NodeCandidate> candidates, int sequence) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        if (candidates.size() == 1) {
            return List.of(candidates.get(0));
        }
        int total = 0;
        int[] weights = new int[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            int w = candidates.get(i).weight() == null || candidates.get(i).weight() <= 0
                    ? 100 : candidates.get(i).weight();
            weights[i] = w;
            total += w;
        }
        int pos = Math.floorMod(sequence, total);
        int start = 0;
        int acc = 0;
        for (int i = 0; i < weights.length; i++) {
            acc += weights[i];
            if (pos < acc) {
                start = i;
                break;
            }
        }
        List<NodeCandidate> ordered = new ArrayList<>(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            ordered.add(candidates.get((start + i) % candidates.size()));
        }
        return ordered;
    }

    private Map<String, Object> probeAndSave(CollectionServiceNodeEntity entity) {
        long start = System.currentTimeMillis();
        boolean ok = false;
        Integer latencyMs;
        String error = null;
        try {
            String url = joinUrl(entity.getBaseUrl(), probePath);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(Math.max(1, probeTimeoutSeconds)))
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = probeClient.send(request, HttpResponse.BodyHandlers.ofString());
            latencyMs = (int) (System.currentTimeMillis() - start);
            if (response.statusCode() >= 300) {
                error = "HTTP " + response.statusCode();
            } else {
                JsonNode root = StringUtils.hasText(response.body()) ? objectMapper.readTree(response.body()) : null;
                int code = root != null && root.has("code") ? root.get("code").asInt(-1) : 0;
                if (code != 0) {
                    String msg = root != null && root.has("msg") ? root.get("msg").asText("") : "";
                    error = "响应 code=" + code + (StringUtils.hasText(msg) ? "：" + msg : "");
                } else {
                    ok = true;
                }
            }
        } catch (Exception e) {
            latencyMs = (int) (System.currentTimeMillis() - start);
            error = rootMessage(e);
        }
        LocalDateTime now = LocalDateTime.now();
        String truncatedError = truncate(error, 500);
        nodeMapper.update(null, new LambdaUpdateWrapper<CollectionServiceNodeEntity>()
                .eq(CollectionServiceNodeEntity::getNodeId, entity.getNodeId())
                .set(CollectionServiceNodeEntity::getLastProbeTime, now)
                .set(CollectionServiceNodeEntity::getLastProbeOk, ok)
                .set(CollectionServiceNodeEntity::getLastLatencyMs, latencyMs)
                .set(CollectionServiceNodeEntity::getLastError, truncatedError)
                .set(CollectionServiceNodeEntity::getUpdateTime, now));
        entity.setLastProbeTime(now);
        entity.setLastProbeOk(ok);
        entity.setLastLatencyMs(latencyMs);
        entity.setLastError(truncatedError);
        return nodeView(entity);
    }

    private Map<String, Object> nodeView(CollectionServiceNodeEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nodeId", e.getNodeId());
        m.put("nodeName", e.getNodeName());
        m.put("baseUrl", e.getBaseUrl());
        m.put("weight", e.getWeight());
        m.put("status", e.getStatus());
        m.put("sortNo", e.getSortNo());
        m.put("remark", e.getRemark());
        m.put("lastProbeTime", e.getLastProbeTime());
        m.put("lastProbeOk", e.getLastProbeOk());
        m.put("lastLatencyMs", e.getLastLatencyMs());
        m.put("lastError", e.getLastError());
        m.put("healthy", STATUS_ENABLED.equals(e.getStatus()) && !Boolean.FALSE.equals(e.getLastProbeOk()));
        m.put("ownerId", e.getOwnerId());
        m.put("createTime", e.getCreateTime());
        m.put("updateTime", e.getUpdateTime());
        return m;
    }

    private CollectionServiceNodeEntity requireNode(String nodeId) {
        CollectionServiceNodeEntity entity = nodeMapper.selectById(nodeId);
        if (entity == null) {
            throw BizException.notFound("采集服务节点不存在：" + nodeId);
        }
        return entity;
    }

    private void ensureUniqueUrl(String baseUrl, String excludeNodeId) {
        LambdaQueryWrapper<CollectionServiceNodeEntity> wrapper = new LambdaQueryWrapper<CollectionServiceNodeEntity>()
                .eq(CollectionServiceNodeEntity::getBaseUrl, baseUrl);
        if (StringUtils.hasText(excludeNodeId)) {
            wrapper.ne(CollectionServiceNodeEntity::getNodeId, excludeNodeId);
        }
        Long exists = nodeMapper.selectCount(wrapper);
        if (exists != null && exists > 0) {
            throw BizException.badRequest("节点地址已存在：" + baseUrl);
        }
    }

    static String normalizeBaseUrl(String raw) {
        String url = normalizeBaseUrlQuiet(raw);
        if (url == null) {
            if (!StringUtils.hasText(raw)) {
                throw BizException.badRequest("节点地址不能为空");
            }
            throw BizException.badRequest("节点地址需以 http:// 或 https:// 开头");
        }
        return url;
    }

    static String normalizeBaseUrlQuiet(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String url = raw.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        if (!url.matches("(?i)^https?://[^\\s/]+.*$")) {
            return null;
        }
        return url;
    }

    private Integer normalizeWeight(Integer weight) {
        if (weight == null) {
            return 100;
        }
        if (weight < 1 || weight > 10000) {
            throw BizException.badRequest("节点权重需在 1~10000 之间");
        }
        return weight;
    }

    private String normalizeStatus(String raw) {
        return STATUS_DISABLED.equals(raw) ? STATUS_DISABLED : STATUS_ENABLED;
    }

    private String requireText(String raw, String label) {
        if (!StringUtils.hasText(raw)) {
            throw BizException.badRequest(label + "不能为空");
        }
        return raw.trim();
    }

    private String trimToNull(String raw) {
        return StringUtils.hasText(raw) ? raw.trim() : null;
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private String joinUrl(String baseUrl, String path) {
        String base = normalizeBaseUrlQuiet(baseUrl);
        if (base == null) {
            throw new IllegalArgumentException("非法节点地址：" + baseUrl);
        }
        String p = StringUtils.hasText(path) ? path.trim() : "/";
        if (p.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
            return p;
        }
        return base + (p.startsWith("/") ? p : "/" + p);
    }

    private String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        String msg = cur.getMessage();
        return StringUtils.hasText(msg) ? msg : cur.getClass().getSimpleName();
    }

    public record NodeCandidate(String nodeId, String nodeName, String baseUrl, Integer weight, Boolean lastProbeOk) {
    }
}
