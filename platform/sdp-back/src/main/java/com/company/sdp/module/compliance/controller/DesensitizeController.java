package com.company.sdp.module.compliance.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.company.sdp.common.BizException;
import com.company.sdp.common.R;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.compliance.application.MaskingService;
import com.company.sdp.module.compliance.entity.DesensitizeRule;
import com.company.sdp.module.compliance.mapper.DesensitizeRuleMapper;
import com.company.sdp.module.m3auth.entity.SysRole;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.mapper.RoleMapper;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import com.company.sdp.security.SecurityUtils;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * FR-08 合规最小集：脱敏规则维护（列表 / 新增 / 修改 / 启停）。
 * 结果查询与导出统一经 MaskingService 实时套用规则。
 */
@RestController
@RequestMapping("/api/v1/compliance/desensitize")
@RequiredArgsConstructor
public class DesensitizeController {

    private final DesensitizeRuleMapper ruleMapper;
    private final MaskingService maskingService;
    private final AuditService auditService;
    private final UserMapper userMapper;
    private final RoleMapper roleMapper;

    /** 可选角色清单：供规则配置「生效角色」使用（合规角色无 system:role 权限）。 */
    @GetMapping("/roles")
    @PreAuthorize("hasAuthority('compliance:view')")
    public R<List<Map<String, Object>>> roles() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (SysRole role : roleMapper.selectList(new LambdaQueryWrapper<SysRole>().orderByAsc(SysRole::getRoleId))) {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("roleCode", role.getRoleCode());
            vo.put("roleName", role.getRoleName());
            list.add(vo);
        }
        return R.ok(list);
    }

    @GetMapping
    @PreAuthorize("hasAuthority('compliance:view')")
    public R<List<DesensitizeRule>> list() {
        List<DesensitizeRule> rules = ruleMapper.selectList(new LambdaQueryWrapper<DesensitizeRule>()
                .orderByAsc(DesensitizeRule::getPriority));
        fillOwnerNames(rules);
        return R.ok(rules);
    }

    /** 列表展示：按 ownerId 填充创建人姓名（无对应用户时回退 ownerId）。 */
    private void fillOwnerNames(List<DesensitizeRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return;
        }
        Set<String> ids = rules.stream().map(DesensitizeRule::getOwnerId)
                .filter(StringUtils::hasText).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Map<String, String> names = new LinkedHashMap<>();
        for (SysUser u : userMapper.selectBatchIds(ids)) {
            names.put(u.getUserId(), StringUtils.hasText(u.getRealName()) ? u.getRealName() : u.getUsername());
        }
        for (DesensitizeRule r : rules) {
            r.setOwnerName(StringUtils.hasText(r.getOwnerId())
                    ? names.getOrDefault(r.getOwnerId(), r.getOwnerId()) : "系统");
        }
    }

    @PostMapping
    @PreAuthorize("hasAuthority('compliance:manage')")
    public R<DesensitizeRule> create(@Valid @RequestBody RuleDTO dto) {
        DesensitizeRule rule = new DesensitizeRule();
        rule.setRuleId(com.company.sdp.common.Ids.id("dr"));
        rule.setFieldName(dto.getFieldName());
        rule.setSensitiveType(dto.getSensitiveType());
        rule.setMaskRule(dto.getMaskRule());
        rule.setScope(dto.getScope());
        rule.setRoleScope(resolveRoleScope(dto.getRoleScope()));
        rule.setSecurityLevel(resolveLevel(dto.getSecurityLevel()));
        rule.setPriority(dto.getPriority() == null ? 50 : dto.getPriority());
        rule.setStatus(dto.getStatus() == null ? "启用" : dto.getStatus());
        rule.setOwnerId(SecurityUtils.userId());
        rule.setCreateTime(LocalDateTime.now());
        rule.setUpdateTime(LocalDateTime.now());
        ruleMapper.insert(rule);
        maskingService.invalidate();
        auditService.record("compliance", "desensitize_create", rule.getRuleId(),
                "新增脱敏规则 " + rule.getFieldName() + " -> " + rule.getMaskRule()
                        + "（分级 " + rule.getSecurityLevel() + "）" + describeRoleScope(rule.getRoleScope()));
        return R.ok(rule);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('compliance:manage')")
    public R<DesensitizeRule> update(@PathVariable String id, @Valid @RequestBody RuleDTO dto) {
        DesensitizeRule rule = ruleMapper.selectById(id);
        if (rule == null) {
            throw BizException.notFound("脱敏规则不存在：" + id);
        }
        rule.setFieldName(dto.getFieldName());
        rule.setSensitiveType(dto.getSensitiveType());
        rule.setMaskRule(dto.getMaskRule());
        rule.setScope(dto.getScope());
        rule.setRoleScope(resolveRoleScope(dto.getRoleScope()));
        rule.setSecurityLevel(resolveLevel(dto.getSecurityLevel()));
        if (dto.getPriority() != null) {
            rule.setPriority(dto.getPriority());
        }
        if (StringUtils.hasText(dto.getStatus())) {
            rule.setStatus(dto.getStatus());
        }
        rule.setUpdateTime(LocalDateTime.now());
        // 显式 set：scope / role_scope 支持清空，避免 updateById 忽略 null 导致取消配置不生效
        ruleMapper.update(null, new LambdaUpdateWrapper<DesensitizeRule>()
                .eq(DesensitizeRule::getRuleId, id)
                .set(DesensitizeRule::getFieldName, rule.getFieldName())
                .set(DesensitizeRule::getSensitiveType, rule.getSensitiveType())
                .set(DesensitizeRule::getMaskRule, rule.getMaskRule())
                .set(DesensitizeRule::getScope, rule.getScope())
                .set(DesensitizeRule::getRoleScope, rule.getRoleScope())
                .set(DesensitizeRule::getSecurityLevel, rule.getSecurityLevel())
                .set(DesensitizeRule::getPriority, rule.getPriority())
                .set(DesensitizeRule::getStatus, rule.getStatus())
                .set(DesensitizeRule::getUpdateTime, rule.getUpdateTime()));
        maskingService.invalidate();
        auditService.record("compliance", "desensitize_update", id,
                "修改脱敏规则 " + rule.getFieldName() + " -> " + rule.getMaskRule()
                        + "（分级 " + rule.getSecurityLevel() + "）" + describeRoleScope(rule.getRoleScope()));
        return R.ok(rule);
    }

    /** 校验并归一化生效角色：角色编码必须存在于 sys_role，空值表示对全部非明文角色生效。 */
    private String resolveRoleScope(String raw) {
        List<String> codes = maskingService.parseRoleScope(raw);
        if (codes.isEmpty()) {
            return null;
        }
        Set<String> valid = roleMapper.selectList(new LambdaQueryWrapper<SysRole>()).stream()
                .map(SysRole::getRoleCode).collect(Collectors.toSet());
        for (String code : codes) {
            if (!valid.contains(code)) {
                throw BizException.badRequest("角色编码不存在：" + code);
            }
        }
        return maskingService.normalizeRoleScope(raw);
    }

    private String describeRoleScope(String roleScope) {
        return StringUtils.hasText(roleScope) ? "（生效角色 " + roleScope + "）" : "（默认范围）";
    }

    /** 校验数据分级：仅允许 公开/内部/敏感/机密，未填按「内部」（历史默认行为）。 */
    private String resolveLevel(String raw) {
        if (!StringUtils.hasText(raw)) {
            return MaskingService.LEVEL_INTERNAL;
        }
        String level = raw.trim();
        if (!MaskingService.LEVELS.contains(level)) {
            throw BizException.badRequest("数据分级不合法：" + raw + "（可选 " + String.join("/", MaskingService.LEVELS) + "）");
        }
        return level;
    }

    @PostMapping("/{id}/toggle")
    @PreAuthorize("hasAuthority('compliance:manage')")
    public R<DesensitizeRule> toggle(@PathVariable String id, @RequestParam boolean enabled) {
        DesensitizeRule rule = ruleMapper.selectById(id);
        if (rule == null) {
            throw BizException.notFound("脱敏规则不存在：" + id);
        }
        rule.setStatus(enabled ? "启用" : "停用");
        rule.setUpdateTime(LocalDateTime.now());
        ruleMapper.updateById(rule);
        maskingService.invalidate();
        auditService.record("compliance", "desensitize_toggle", id,
                (enabled ? "启用" : "停用") + "脱敏规则 " + rule.getFieldName());
        return R.ok(rule);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('compliance:manage')")
    public R<Void> delete(@PathVariable String id) {
        DesensitizeRule rule = ruleMapper.selectById(id);
        if (rule == null) {
            throw BizException.notFound("脱敏规则不存在：" + id);
        }
        ruleMapper.deleteById(id);
        maskingService.invalidate();
        auditService.record("compliance", "desensitize_delete", id,
                "删除脱敏规则 " + rule.getFieldName() + " -> " + rule.getMaskRule());
        return R.ok();
    }

    @Data
    public static class RuleDTO {
        @NotBlank(message = "字段名不能为空")
        private String fieldName;
        private String sensitiveType;
        /** keep(3,4) / hash(SHA256) / full */
        @NotBlank(message = "脱敏方式不能为空")
        private String maskRule;
        private String scope;
        /** 生效角色编码数组（JSON 数组或逗号分隔），为空表示按分级默认范围生效 */
        private String roleScope;
        /** 字段数据分级：公开/内部/敏感/机密，未填按「内部」 */
        private String securityLevel;
        private Integer priority;
        private String status;
    }
}
