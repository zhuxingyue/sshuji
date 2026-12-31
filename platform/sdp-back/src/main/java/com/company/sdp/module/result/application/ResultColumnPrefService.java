package com.company.sdp.module.result.application;

import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.module.result.entity.ResultTableMeta;
import com.company.sdp.module.result.infrastructure.ResultColumnPrefRepository;
import com.company.sdp.security.DataScopeService;
import com.company.sdp.security.SecurityUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 采集结果列表「显示字段」用户偏好：按 用户 + 需求 + 结果子表 记录已勾选的列，
 * 页面刷新或重新登录后据此恢复，避免每次进入都要重新勾选。
 * 偏好只存物理列名（与前端选择器口径一致），列映射变更后失效项由前端剔除。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResultColumnPrefService {

    /** 单表最多允许勾选的列数，防止偏好 JSON 无限膨胀 */
    private static final int MAX_COLUMNS = 500;

    private final ResultColumnPrefRepository repository;
    private final ResultTableService resultTableService;
    private final DataScopeService dataScopeService;
    private final ObjectMapper objectMapper;

    /** 读取当前用户的字段偏好；未保存过时 saved=false，前端回退默认前 12 项。 */
    public Map<String, Object> get(String demandId, String tableKey) {
        requireDemand(demandId);
        dataScopeService.assertCanReadDemand(demandId);
        String key = ResultTableService.normalizeTableKey(tableKey);
        String json = repository.find(SecurityUtils.userId(), demandId, key);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("demandId", demandId);
        vo.put("tableKey", key);
        if (!StringUtils.hasText(json)) {
            vo.put("saved", false);
            vo.put("columns", List.of());
            return vo;
        }
        vo.put("saved", true);
        vo.put("columns", parse(json));
        return vo;
    }

    /** 保存字段偏好：仅接受该结果表真实存在的列，非法列直接拒绝。 */
    public Map<String, Object> save(String demandId, String tableKey, List<String> columns) {
        requireDemand(demandId);
        dataScopeService.assertCanReadDemand(demandId);
        String key = ResultTableService.normalizeTableKey(tableKey);
        ResultTableMeta meta = resultTableService.get(demandId, key);
        if (meta == null) {
            throw BizException.badRequest("结果表尚未建表，暂无可保存的字段选择");
        }
        Set<String> available = new LinkedHashSet<>();
        for (ResultTableService.ColumnDef c : resultTableService.columnsOfMeta(meta)) {
            available.add(columnKey(c));
        }
        List<String> requested = columns == null ? List.of() : columns;
        if (requested.size() > MAX_COLUMNS) {
            throw BizException.badRequest("勾选字段过多（上限 " + MAX_COLUMNS + " 个）");
        }
        List<String> valid = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String col : requested) {
            if (!StringUtils.hasText(col)) {
                continue;
            }
            String trimmed = col.trim();
            if (!available.contains(trimmed)) {
                throw BizException.badRequest("字段不属于该结果表：" + trimmed);
            }
            if (seen.add(trimmed)) {
                valid.add(trimmed);
            }
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(valid);
        } catch (Exception e) {
            throw BizException.badRequest("字段偏好序列化失败：" + e.getMessage());
        }
        repository.upsert(Ids.id("P"), SecurityUtils.userId(), demandId, key, json);
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("saved", true);
        vo.put("columns", valid);
        return vo;
    }

    private void requireDemand(String demandId) {
        if (!StringUtils.hasText(demandId)) {
            throw BizException.badRequest("缺少需求编号");
        }
    }

    /** 与前端选择器口径一致：优先物理列名，回退结果字段名。 */
    private String columnKey(ResultTableService.ColumnDef c) {
        return StringUtils.hasText(c.column()) ? c.column() : c.resultField();
    }

    private List<String> parse(String json) {
        try {
            List<String> list = objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
            return list == null ? List.of() : list;
        } catch (Exception e) {
            log.warn("字段偏好解析失败，按未保存处理：{}", e.getMessage());
            return List.of();
        }
    }
}
