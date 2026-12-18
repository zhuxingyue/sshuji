package com.company.sdp.integration.datasource.impl;

import com.company.sdp.integration.datasource.SourceAdapter;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 自动化脚本（AI 形式）数据源：当前为预留能力，仅占位注册类型与配置入口，后续迭代接入 AI 生成脚本与沙箱执行。
 */
@Component
public class AiScriptSourceAdapter implements SourceAdapter {

    public static final String TYPE = "AI_SCRIPT";

    private static final String RESERVED_MESSAGE = "自动化脚本（AI）为预留能力，将在后续迭代实现";

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public ProbeResult probe(Map<String, Object> config) {
        return new ProbeResult(false, 0, RESERVED_MESSAGE);
    }

    @Override
    public List<Map<String, Object>> fetch(Map<String, Object> config, int maxRows) {
        throw new IllegalStateException(RESERVED_MESSAGE);
    }
}
