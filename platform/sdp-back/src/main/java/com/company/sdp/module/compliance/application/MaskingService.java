package com.company.sdp.module.compliance.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.company.sdp.module.compliance.entity.DesensitizeRule;
import com.company.sdp.module.compliance.mapper.DesensitizeRuleMapper;
import com.company.sdp.module.m2source.infrastructure.CredentialCipher;
import com.company.sdp.security.SecurityUtils;
import com.company.sdp.security.UserPrincipal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FR-08 出参脱敏与字段分级：按 desensitize_rule 实时处理结果出参（列表 / 详情 / 导出）。
 * 规则 mask_rule 支持 keep(3,4) / hash(SHA256) / full。
 * 规则 role_scope 声明生效角色（JSON 数组）：为空时按分级默认范围生效，非空时仅对声明角色生效。
 * 规则 security_level 声明字段数据分级：
 * 公开=不脱敏；内部=非明文角色脱敏（管理员/合规管理员明文，历史默认行为）；
 * 敏感=未声明 role_scope 时全员脱敏；机密=入库加密且默认全员遮蔽，仅 role_scope 显式授权角色解密可见明文。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MaskingService {

    private static final Pattern KEEP = Pattern.compile("keep\\((\\d+),(\\d+)\\)");
    /** 机密级字段对未授权角色的统一遮蔽值 */
    private static final String SECRET_MASK = "***";

    /** 数据分级取值（由低到高），用于校验与取最高级 */
    public static final List<String> LEVELS = List.of("公开", "内部", "敏感", "机密");
    public static final String LEVEL_PUBLIC = "公开";
    public static final String LEVEL_INTERNAL = "内部";
    public static final String LEVEL_SENSITIVE = "敏感";
    public static final String LEVEL_SECRET = "机密";

    private final DesensitizeRuleMapper ruleMapper;
    private final ObjectMapper objectMapper;
    private final CredentialCipher credentialCipher;
    private volatile List<DesensitizeRule> cache;
    private volatile long cacheAt;

    public Map<String, Object> maskData(Map<String, Object> data) {
        if (data == null || data.isEmpty()) {
            return data;
        }
        UserPrincipal principal = SecurityUtils.currentOrNull();
        Set<String> roles = principal == null || principal.getRoles() == null
                ? Set.of() : principal.getRoles();
        boolean plain = canSeePlain(roles);
        List<DesensitizeRule> matched = new ArrayList<>();
        Set<String> hidden = new LinkedHashSet<>();
        for (DesensitizeRule rule : rules()) {
            if (!applies(rule, roles, plain)) {
                continue;
            }
            matched.add(rule);
            if (LEVEL_SECRET.equals(levelOf(rule)) && !authorized(rule, roles)) {
                // 未获解密授权的机密字段：不做解密尝试，直接遮蔽
                hidden.add(rule.getFieldName());
            }
        }
        boolean needDecrypt = hasCipher(data, hidden);
        if (matched.isEmpty() && !needDecrypt) {
            return data;
        }
        Map<String, Object> out = new LinkedHashMap<>(data);
        // 1. 先解密历史按机密级入库的字段：保证分级下调或规则删除后数据仍可读，不会返回密文原文
        for (Map.Entry<String, Object> e : out.entrySet()) {
            if (hidden.contains(e.getKey())) {
                continue;
            }
            Object v = e.getValue();
            if (v instanceof String text && credentialCipher.isEncrypted(text)) {
                e.setValue(decryptOrSelf(text));
            }
        }
        // 2. 再按当前生效规则处理出参
        for (DesensitizeRule rule : matched) {
            String field = rule.getFieldName();
            if (!out.containsKey(field)) {
                continue;
            }
            Object v = out.get(field);
            if (v == null) {
                continue;
            }
            if (hidden.contains(field)) {
                out.put(field, SECRET_MASK);
                continue;
            }
            if (LEVEL_SECRET.equals(levelOf(rule))) {
                // 机密：仅 role_scope 显式授权角色解密可见明文
                out.put(field, decryptOrSelf(String.valueOf(v)));
                continue;
            }
            out.put(field, applyRule(String.valueOf(v), rule.getMaskRule()));
        }
        return out;
    }

    /**
     * 供 Agent 工具接口读取数据源样例时的强制脱敏：Agent 无业务角色，不按 role_scope 豁免。
     * 公开级保留原值；机密级统一遮蔽；其余分级无条件套用 mask_rule（未配置规则时遮蔽）。
     */
    public Map<String, Object> maskForAgent(Map<String, Object> data) {
        if (data == null || data.isEmpty()) {
            return data;
        }
        Map<String, Object> out = new LinkedHashMap<>(data);
        for (DesensitizeRule rule : rules()) {
            String field = rule.getFieldName();
            if (!out.containsKey(field) || out.get(field) == null) {
                continue;
            }
            String level = levelOf(rule);
            if (LEVEL_PUBLIC.equals(level)) {
                continue;
            }
            if (LEVEL_SECRET.equals(level) || !StringUtils.hasText(rule.getMaskRule())) {
                out.put(field, SECRET_MASK);
                continue;
            }
            out.put(field, applyRule(String.valueOf(out.get(field)), rule.getMaskRule()));
        }
        return out;
    }

    /** 是否存在可解密的密文字段（被遮蔽的机密字段除外）。 */
    private boolean hasCipher(Map<String, Object> data, Set<String> hidden) {
        for (Map.Entry<String, Object> e : data.entrySet()) {
            Object v = e.getValue();
            if (!hidden.contains(e.getKey()) && v instanceof String text && credentialCipher.isEncrypted(text)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 规则是否对当前用户生效：
     * 公开级永不生效；机密级恒生效（授权角色解密、其余遮蔽）；
     * 其余分级声明了 role_scope 时仅对声明角色生效，未声明时敏感=全员生效、内部=仅非明文角色生效。
     */
    private boolean applies(DesensitizeRule rule, Set<String> roles, boolean plain) {
        String level = levelOf(rule);
        if (LEVEL_PUBLIC.equals(level)) {
            return false;
        }
        if (LEVEL_SECRET.equals(level)) {
            return true;
        }
        List<String> scope = parseRoleScope(rule.getRoleScope());
        if (!scope.isEmpty()) {
            return containsAny(scope, roles);
        }
        if (LEVEL_SENSITIVE.equals(level)) {
            return true;
        }
        return !plain;
    }

    /** 机密级明文授权：仅 role_scope 显式声明的角色可解密。 */
    private boolean authorized(DesensitizeRule rule, Set<String> roles) {
        return containsAny(parseRoleScope(rule.getRoleScope()), roles);
    }

    private boolean containsAny(List<String> scope, Set<String> roles) {
        for (String role : scope) {
            if (roles.contains(role)) {
                return true;
            }
        }
        return false;
    }

    /** 规则分级：未配置时按「内部」处理（保持历史行为）。 */
    private String levelOf(DesensitizeRule rule) {
        return StringUtils.hasText(rule.getSecurityLevel())
                ? rule.getSecurityLevel().trim() : LEVEL_INTERNAL;
    }

    /** 同一字段可能配置多条规则：取分级最高的一条作为该字段的分级口径。 */
    private DesensitizeRule ruleOf(String fieldName) {
        if (!StringUtils.hasText(fieldName)) {
            return null;
        }
        DesensitizeRule best = null;
        for (DesensitizeRule rule : rules()) {
            if (fieldName.equals(rule.getFieldName())
                    && (best == null || LEVELS.indexOf(levelOf(rule)) > LEVELS.indexOf(levelOf(best)))) {
                best = rule;
            }
        }
        return best;
    }

    /**
     * 规则匹配口径：物理列名优先，其次业务字段名（目标字段）。
     * 结果数据的真实字段是物理列，历史按列名（如 id_card）配置的规则不会因目标字段改名而失效。
     */
    private DesensitizeRule ruleOf(String column, String alias) {
        DesensitizeRule rule = ruleOf(column);
        if (rule == null && StringUtils.hasText(alias) && !alias.equals(column)) {
            rule = ruleOf(alias);
        }
        return rule;
    }

    /** 按物理列名（优先）/ 目标字段名（回退）取字段数据分级。 */
    public String levelOfColumn(String column, String alias) {
        DesensitizeRule rule = ruleOf(column, alias);
        return rule == null ? null : levelOf(rule);
    }

    /** 按物理列名（优先）/ 目标字段名（回退）取字段敏感类型。 */
    public String sensitiveTypeOfColumn(String column, String alias) {
        DesensitizeRule best = ruleOf(column, alias);
        if (best == null) {
            return null;
        }
        if (StringUtils.hasText(best.getSensitiveType())) {
            return best.getSensitiveType();
        }
        for (DesensitizeRule rule : rules()) {
            String name = rule.getFieldName();
            if (StringUtils.hasText(name) && (name.equals(column) || name.equals(alias))
                    && StringUtils.hasText(rule.getSensitiveType())) {
                return rule.getSensitiveType();
            }
        }
        return null;
    }

    /**
     * 按物理列名口径脱敏：columnData 的 key 为物理列名，aliasByColumn 为 列名→目标字段名。
     * 规则可按物理列名或目标字段名命中；返回值仍以物理列名为 key。
     */
    public Map<String, Object> maskColumns(Map<String, Object> columnData, Map<String, String> aliasByColumn) {
        if (columnData == null || columnData.isEmpty()) {
            return columnData;
        }
        Map<String, String> ruleKeyByColumn = new LinkedHashMap<>();
        Map<String, Object> remapped = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : columnData.entrySet()) {
            String column = e.getKey();
            String alias = aliasByColumn == null ? null : aliasByColumn.get(column);
            String ruleKey = ruleOf(column) != null || !StringUtils.hasText(alias) ? column : alias;
            if (remapped.containsKey(ruleKey)) {
                ruleKey = column;
            }
            ruleKeyByColumn.put(column, ruleKey);
            remapped.put(ruleKey, e.getValue());
        }
        Map<String, Object> masked = maskData(remapped);
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : columnData.entrySet()) {
            out.put(e.getKey(), masked.get(ruleKeyByColumn.get(e.getKey())));
        }
        return out;
    }

    /** 字段数据分级（无启用规则时返回 null）。 */
    public String levelOfField(String fieldName) {
        DesensitizeRule rule = ruleOf(fieldName);
        return rule == null ? null : levelOf(rule);
    }

    /** 字段敏感类型：优先取分级最高规则的敏感类型（无启用规则时返回 null）。 */
    public String sensitiveTypeOf(String fieldName) {
        if (!StringUtils.hasText(fieldName)) {
            return null;
        }
        DesensitizeRule best = ruleOf(fieldName);
        if (best == null) {
            return null;
        }
        if (StringUtils.hasText(best.getSensitiveType())) {
            return best.getSensitiveType();
        }
        for (DesensitizeRule rule : rules()) {
            if (fieldName.equals(rule.getFieldName()) && StringUtils.hasText(rule.getSensitiveType())) {
                return rule.getSensitiveType();
            }
        }
        return null;
    }

    /** 一组字段中的最高数据分级（均无规则时返回 null）。 */
    public String maxLevel(Collection<String> fieldNames) {
        String max = null;
        if (fieldNames == null) {
            return null;
        }
        for (String field : fieldNames) {
            String level = levelOfField(field);
            if (level != null && (max == null || LEVELS.indexOf(level) > LEVELS.indexOf(max))) {
                max = level;
            }
        }
        return max;
    }

    /** 写入侧：机密级字段入库前加密（已加密值幂等跳过）。 */
    public String encryptIfSecret(String fieldName, String value) {
        return encryptIfSecret(fieldName, null, value);
    }

    /** 写入侧：按物理列名（优先）/ 目标字段名（回退）匹配规则，机密级字段入库前加密。 */
    public String encryptIfSecret(String column, String alias, String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        DesensitizeRule rule = ruleOf(column, alias);
        if (rule == null || !LEVEL_SECRET.equals(levelOf(rule))) {
            return value;
        }
        return credentialCipher.encrypt(value);
    }

    /** 解密读取：非密文（历史明文数据）原样返回，解密失败也不影响整体查询。 */
    private String decryptOrSelf(String value) {
        if (!credentialCipher.isEncrypted(value)) {
            return value;
        }
        try {
            return credentialCipher.decrypt(value);
        } catch (Exception e) {
            log.warn("机密字段解密失败，按原值输出：{}", e.getMessage());
            return SECRET_MASK;
        }
    }

    /** role_scope 解析：兼容 JSON 数组与逗号/分号分隔，空值返回空列表。 */
    public List<String> parseRoleScope(String raw) {
        Set<String> codes = new LinkedHashSet<>();
        if (!StringUtils.hasText(raw)) {
            return new ArrayList<>();
        }
        String text = raw.trim();
        if (text.startsWith("[")) {
            try {
                List<String> parsed = objectMapper.readValue(text, new TypeReference<List<String>>() {
                });
                for (String c : parsed) {
                    if (StringUtils.hasText(c)) {
                        codes.add(c.trim().toUpperCase());
                    }
                }
                return new ArrayList<>(codes);
            } catch (Exception e) {
                log.warn("脱敏规则 role_scope 不是合法 JSON 数组，按分隔符解析：{}", text);
            }
        }
        for (String c : text.split("[,;]")) {
            if (StringUtils.hasText(c)) {
                codes.add(c.trim().toUpperCase());
            }
        }
        return new ArrayList<>(codes);
    }

    /** 规则维护入参归一化：返回标准 JSON 数组字符串；无有效角色返回 null。 */
    public String normalizeRoleScope(String raw) {
        List<String> codes = parseRoleScope(raw);
        if (codes.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(codes);
        } catch (Exception e) {
            return String.join(",", codes);
        }
    }

    public List<DesensitizeRule> rules() {
        long now = System.currentTimeMillis();
        if (cache == null || now - cacheAt > 60_000) {
            cache = ruleMapper.selectList(new LambdaQueryWrapper<DesensitizeRule>()
                    .eq(DesensitizeRule::getStatus, "启用")
                    .orderByAsc(DesensitizeRule::getPriority));
            cacheAt = now;
        }
        return cache;
    }

    /** 规则维护后主动失效缓存，避免最长 60s 的生效延迟。 */
    public void invalidate() {
        cache = null;
        cacheAt = 0L;
    }

    public String applyRule(String value, String maskRule) {
        if (value == null || maskRule == null) {
            return value;
        }
        if (maskRule.startsWith("hash")) {
            return sha256(value);
        }
        if ("full".equalsIgnoreCase(maskRule)) {
            return "***";
        }
        Matcher m = KEEP.matcher(maskRule);
        if (m.find()) {
            int head = Integer.parseInt(m.group(1));
            int tail = Integer.parseInt(m.group(2));
            if (value.length() <= head + tail) {
                return "***";
            }
            StringBuilder sb = new StringBuilder();
            sb.append(value, 0, head);
            sb.append("*".repeat(value.length() - head - tail));
            if (tail > 0) {
                sb.append(value.substring(value.length() - tail));
            }
            return sb.toString();
        }
        return value;
    }

    private boolean canSeePlain(Set<String> roles) {
        return roles.contains("ROLE_ADMIN") || roles.contains("ROLE_COMPLIANCE");
    }

    private String sha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString().substring(0, 16);
        } catch (Exception e) {
            return "***";
        }
    }
}
