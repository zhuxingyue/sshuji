package com.company.sdp.integration.datasource;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class SourceAdapterFactory {

    private final Map<String, SourceAdapter> adapters = new HashMap<>();

    public SourceAdapterFactory(List<SourceAdapter> list) {
        list.forEach(a -> adapters.put(a.type(), a));
    }

    public SourceAdapter get(String sourceType) {
        SourceAdapter adapter = adapters.get(sourceType);
        if (adapter == null) {
            throw new IllegalArgumentException("暂不支持的数据源类型：" + sourceType);
        }
        return adapter;
    }

    public boolean supports(String sourceType) {
        return adapters.containsKey(sourceType);
    }
}
