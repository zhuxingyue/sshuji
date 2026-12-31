package com.company.sdp.module.m1demand.api;

import java.util.ArrayList;
import java.util.List;

/**
 * M1 对外进程内接口：供 M8 调度 / Worker 执行链路读取需求快照与映射规则。
 */
public interface DemandApi {

    Snapshot load(String demandId);

    List<Mapping> mappings(String demandId, int version);

    /** 需求关联数据源：仅允许「开发中」需求绑定，绑定后状态进入「采集中」。 */
    void bindSource(String demandId, String sourceId, String sourceType);

    /** 数据源是否已被需求关联（关联中的数据源禁止删除；含 demand_source 多源绑定）。 */
    boolean isSourceBound(String sourceId);

    /** 需求全部数据源绑定（按 sort_no、创建时间升序）。 */
    List<Binding> bindings(String demandId);

    /** 按绑定ID读取数据源绑定（不存在返回 null）。 */
    Binding binding(String demandSourceId);

    record Snapshot(String demandId, String demandName, String status, String sourceId, String sourceType,
                    String ownerId, int version, String sourceConfig, String resultTableName) {
    }

    /** 需求-数据源绑定快照；sourceKey=default 为存量/单源默认绑定。 */
    record Binding(String demandSourceId, String demandId, String sourceId, String sourceKey,
                   String sourceConfig, Integer sortNo, String status) {

        public boolean enabled() {
            return status == null || status.isBlank() || "启用".equals(status);
        }

        public boolean defaultSource() {
            return sourceKey == null || sourceKey.isBlank() || "default".equals(sourceKey);
        }
    }

    /** 多源按源分表：默认绑定沿用原 tableKey，新绑定为 source_key 或 source_key__原tableKey。 */
    static String effectiveTableKey(String sourceKey, String tableKey) {
        String tk = normalizeTableKey(tableKey);
        if (sourceKey == null || sourceKey.isBlank() || "default".equals(sourceKey)) {
            return tk;
        }
        return tk.isEmpty() ? sourceKey : sourceKey + "__" + tk;
    }

    /**
     * 字段映射：resultField 为目标字段（业务口径，默认等同业务含义），sourceField 为源字段（物理列口径）。
     * bizMeaning 为业务含义，建表时作为物理列注释；为空时按 resultField 兜底。
     */
    record Mapping(String resultField, String sourceField, String dataType, String transformRule,
                   String validateRule, String defaultValue, boolean required, String tableKey,
                   String bizMeaning) {
    }

    /** 结果子表键归一：去空白，null 统一为空串（默认表）。 */
    static String normalizeTableKey(String tableKey) {
        return tableKey == null ? "" : tableKey.trim();
    }

    /** 取指定结果表的字段映射：精确匹配优先，子表未配置时回退默认表映射（单表兼容）。 */
    static List<Mapping> forTable(List<Mapping> all, String tableKey) {
        if (all == null || all.isEmpty()) {
            return List.of();
        }
        String key = normalizeTableKey(tableKey);
        List<Mapping> exact = new ArrayList<>();
        for (Mapping m : all) {
            if (normalizeTableKey(m.tableKey()).equals(key)) {
                exact.add(m);
            }
        }
        if (!exact.isEmpty() || key.isEmpty()) {
            return exact;
        }
        List<Mapping> fallback = new ArrayList<>();
        for (Mapping m : all) {
            if (normalizeTableKey(m.tableKey()).isEmpty()) {
                fallback.add(m);
            }
        }
        return fallback;
    }
}
