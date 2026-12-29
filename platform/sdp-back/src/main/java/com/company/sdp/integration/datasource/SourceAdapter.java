package com.company.sdp.integration.datasource;

import java.util.List;
import java.util.Map;

/**
 * 数据源适配器 SPI：新增数据源类型 = 实现一个 Adapter + 注册，不改主干（PRD 7.4）。
 */
public interface SourceAdapter {

    /** 多结果表适配器在每行数据上标记来源结果表名的保留键（映射/入库前会移除）。 */
    String RESULT_TABLE_MARKER = "__sdp_result_table";

    /** 多轮排空时后续轮次的配置标记：本次已触发过采集，只按新水位读取结果，避免重复触发采集服务。 */
    String SKIP_TRIGGER = "__sdp_skip_trigger";

    /**
     * 适配器在 fetch 后写入配置的产物元信息键（沙箱/产物引用 sha256/bytes/expiresAt 等），
     * 由 CollectExecutor 读取为 IngestService.ArtifactMeta 后进入受控入库幂等台账。
     */
    String RESULT_META = "__sdp_result_meta";

    /** DB / API / FILE / WEB */
    String type();

    ProbeResult probe(Map<String, Object> config);

    List<Map<String, Object>> fetch(Map<String, Object> config, int maxRows);

    record ProbeResult(boolean ok, long latencyMs, String message) {
    }
}
