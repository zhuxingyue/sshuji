package com.company.sdp.module.m2source.application;

import com.company.sdp.module.m2source.api.SourceApi;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m2source.mapper.SourceMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Map;

@Service
@RequiredArgsConstructor
public class SourceApiImpl implements SourceApi {

    private final SourceMapper sourceMapper;
    private final SourceAppService sourceAppService;
    private final SourceConfigResolver sourceConfigResolver;

    @Override
    public AuthCheck checkAuthorization(String sourceId) {
        if (!StringUtils.hasText(sourceId)) {
            return new AuthCheck(false, false, false, null, null, "未选择数据源");
        }
        DataSourceEntity s = sourceMapper.selectById(sourceId);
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
        DataSourceEntity s = sourceMapper.selectById(sourceId);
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
        DataSourceEntity s = sourceMapper.selectById(sourceId);
        return s == null ? null : s.getSourceType();
    }
}
