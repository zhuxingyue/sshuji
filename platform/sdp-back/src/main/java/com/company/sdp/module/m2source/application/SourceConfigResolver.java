package com.company.sdp.module.m2source.application;

import com.company.sdp.integration.datasource.AuthInjector;
import com.company.sdp.integration.datasource.SourceTypeRegistry;
import com.company.sdp.module.m2credential.application.CredentialService;
import com.company.sdp.module.m2source.entity.DataSourceEntity;
import com.company.sdp.module.m2source.infrastructure.SourceConfigCodec;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据源运行时配置解析（source-config-layers）：四层合并
 * connection < credential 展开 < default_config < 绑定参数覆盖，返回适配器可读的扁平配置。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SourceConfigResolver {

    private final SourceConfigCodec codec;
    private final CredentialService credentialService;
    private final AuthInjector authInjector;
    private final SourceTypeRegistry typeRegistry;

    public Map<String, Object> resolve(DataSourceEntity entity) {
        return resolve(entity, null);
    }

    /**
     * @param bindingConfig 需求绑定层采集参数（可为空；仅白名单键生效）
     */
    public Map<String, Object> resolve(DataSourceEntity entity, Map<String, Object> bindingConfig) {
        Map<String, Object> merged = new LinkedHashMap<>(codec.decrypt(entity.getConnConfig()));

        // 第二层：凭证展开（credential_ref -> credential 解密 -> AuthInjector）
        String credentialRef = entity.getCredentialRef();
        if (StringUtils.hasText(credentialRef)) {
            String authType = credentialService.authTypeOf(credentialRef);
            Map<String, Object> decrypted = credentialService.expandForRuntime(
                    credentialRef, typeRegistry.credentialAuthTypes(entity.getSourceType()));
            Map<String, Object> expanded = authInjector.expand(authType, decrypted);
            merge(merged, expanded);
        }

        // 第三层：数据源默认采集参数（variables 仅作变量定义，不下发给适配器）
        if (StringUtils.hasText(entity.getDefaultConfig())) {
            Map<String, Object> defaults = codec.decrypt(entity.getDefaultConfig());
            defaults.remove("variables");
            merge(merged, defaults);
        }

        // 第四层：绑定参数覆盖（仅类型 bindingKeys 白名单 + variables；连接/凭证键不可覆盖）
        if (bindingConfig != null && !bindingConfig.isEmpty()) {
            List<String> allowed = new ArrayList<>(typeRegistry.bindingKeys(entity.getSourceType()));
            Map<String, Object> filtered = new LinkedHashMap<>();
            bindingConfig.forEach((k, v) -> {
                if (k != null && !k.startsWith("__") && !"variables".equals(k) && allowed.contains(k)) {
                    filtered.put(k, v);
                }
            });
            merge(merged, filtered);
        }
        return merged;
    }

    /** 浅合并 + headers/queryParams/params 等 Map 字段按键合并（覆盖优先）。 */
    private void merge(Map<String, Object> target, Map<String, Object> overlay) {
        if (overlay == null) {
            return;
        }
        overlay.forEach((k, v) -> {
            if (v == null) {
                return;
            }
            Object existing = target.get(k);
            if (existing instanceof Map<?, ?> oldMap && v instanceof Map<?, ?> newMap) {
                Map<String, Object> combined = new LinkedHashMap<>();
                oldMap.forEach((ok, ov) -> combined.put(String.valueOf(ok), ov));
                newMap.forEach((nk, nv) -> combined.put(String.valueOf(nk), nv));
                target.put(k, combined);
            } else {
                target.put(k, v);
            }
        });
    }
}
