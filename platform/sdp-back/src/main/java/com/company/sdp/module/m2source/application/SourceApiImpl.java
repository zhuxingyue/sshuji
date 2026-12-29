package com.company.sdp.module.m2source.application;

import com.company.sdp.integration.datasource.ParamTemplateResolver;
import com.company.sdp.integration.datasource.SourceTypeRegistry;
import com.company.sdp.module.m2source.api.SourceApi;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m2source.infrastructure.SourceConfigCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SourceApi 收口（批次二）：统一经 SourceAppService/解析器读取数据源，不再直读 SourceMapper。
 */
@Service
@RequiredArgsConstructor
public class SourceApiImpl implements SourceApi {

    private final SourceAppService sourceAppService;
    private final SourceConfigResolver sourceConfigResolver;
    private final SourceTypeRegistry typeRegistry;
    private final SourceConfigCodec configCodec;
    private final ParamTemplateResolver templateResolver;

    @Override
    public AuthCheck checkAuthorization(String sourceId) {
        if (!StringUtils.hasText(sourceId)) {
            return new AuthCheck(false, false, false, null, null, "未选择数据源");
        }
        DataSourceEntity s = sourceAppService.find(sourceId);
        if (s == null) {
            return new AuthCheck(false, false, false, null, null, "数据源未登记");
        }
        boolean enabled = "启用".equals(s.getStatus());
        // 数据源注册已取消授权依据字段，仅校验登记且启用状态
        String message = enabled ? null : "数据源已停用";
        return new AuthCheck(true, enabled, true, s.getSourceType(), s.getAuthBasis(), message);
    }

    @Override
    public RobotsCheck robots(String sourceId) {
        if (!StringUtils.hasText(sourceId)) {
            return new RobotsCheck("未校验", null, "未选择数据源", null);
        }
        DataSourceEntity s = sourceAppService.find(sourceId);
        if (s == null) {
            return new RobotsCheck("未校验", null, "数据源未登记", null);
        }
        return new RobotsCheck(StringUtils.hasText(s.getRobotsResult()) ? s.getRobotsResult() : "未校验",
                s.getRobotsUrl(), s.getRobotsDetail(), s.getRobotsCheckedTime());
    }

    @Override
    public Map<String, Object> loadConnConfig(String sourceId) {
        return sourceConfigResolver.resolve(sourceAppService.require(sourceId));
    }

    @Override
    public Map<String, Object> resolveRuntimeConfig(String sourceId, Map<String, Object> bindingConfig) {
        return sourceConfigResolver.resolve(sourceAppService.require(sourceId), bindingConfig);
    }

    @Override
    public String sourceType(String sourceId) {
        DataSourceEntity s = sourceAppService.find(sourceId);
        return s == null ? null : s.getSourceType();
    }

    @Override
    public SourceBrief sourceBrief(String sourceId) {
        DataSourceEntity s = sourceAppService.find(sourceId);
        if (s == null) {
            return null;
        }
        return new SourceBrief(s.getSourceId(), s.getSourceName(), s.getSourceType(), "启用".equals(s.getStatus()));
    }

    @Override
    public List<ParamTemplateResolver.VariableDef> variableDefs(String sourceId) {
        DataSourceEntity s = sourceAppService.find(sourceId);
        if (s == null) {
            return List.of();
        }
        return sourceAppService.variableDefsOf(s);
    }

    @Override
    public void validateBindingConfig(String sourceId, Map<String, Object> bindingConfig) {
        DataSourceEntity s = sourceAppService.require(sourceId);
        if (bindingConfig == null || bindingConfig.isEmpty()) {
            // 仍需校验必填变量是否已在默认配置中提供
            if (!variableDefs(sourceId).isEmpty()) {
                templateResolver.validateValues(variableDefs(sourceId), null);
            }
            return;
        }
        typeRegistry.validateBindingConfig(s.getSourceType(), bindingConfig);
        List<ParamTemplateResolver.VariableDef> defs = variableDefs(sourceId);
        if (!defs.isEmpty() || bindingConfig.containsKey("variables")) {
            templateResolver.validateValues(defs, bindingConfig.get("variables"));
        }
    }

    @Override
    public Map<String, String> resolveVariables(String sourceId, Map<String, Object> bindingConfig) {
        List<ParamTemplateResolver.VariableDef> defs = variableDefs(sourceId);
        Object raw = bindingConfig == null ? null : bindingConfig.get("variables");
        return templateResolver.resolveVariableValues(defs, raw);
    }

    @Override
    public RateLimitInfo rateLimit(String sourceId) {
        DataSourceEntity s = sourceAppService.find(sourceId);
        if (s == null) {
            return new RateLimitInfo(0, 0);
        }
        int rate = s.getRateLimit() == null ? 0 : s.getRateLimit();
        int interval = s.getMinInterval() == null ? 0 : s.getMinInterval();
        return new RateLimitInfo(Math.max(0, rate), Math.max(0, interval));
    }

    /** 便捷：解析并校验绑定配置（供内部使用）。 */
    static Map<String, Object> copy(Map<String, Object> raw) {
        return raw == null ? new LinkedHashMap<>() : new LinkedHashMap<>(raw);
    }
}
