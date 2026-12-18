package com.company.sdp.module.m3auth.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.company.sdp.common.BizException;
import com.company.sdp.common.Ids;
import com.company.sdp.common.PageResult;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.m3auth.dto.UserDTO;
import com.company.sdp.module.m3auth.entity.SysPermission;
import com.company.sdp.module.m3auth.entity.SysRole;
import com.company.sdp.module.m3auth.entity.SysRolePermission;
import com.company.sdp.module.m3auth.entity.SysUser;
import com.company.sdp.module.m3auth.entity.SysUserRole;
import com.company.sdp.module.m3auth.mapper.RoleMapper;
import com.company.sdp.module.m3auth.mapper.SysPermissionMapper;
import com.company.sdp.module.m3auth.mapper.SysRolePermissionMapper;
import com.company.sdp.module.m3auth.mapper.UserMapper;
import com.company.sdp.module.m3auth.mapper.UserRoleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * FR-04 系统管理：用户 / 角色 / 权限点维护（MVP：用户创建、停用、重置密码、角色权限分配）。
 */
@Service
@RequiredArgsConstructor
public class SystemAppService {

    private final UserMapper userMapper;
    private final RoleMapper roleMapper;
    private final UserRoleMapper userRoleMapper;
    private final SysPermissionMapper permissionMapper;
    private final SysRolePermissionMapper rolePermissionMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public PageResult<SysUser> users(long page, long pageSize, String keyword) {
        Page<SysUser> p = userMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<SysUser>()
                        .and(StringUtils.hasText(keyword), w -> w
                                .like(SysUser::getUsername, keyword)
                                .or().like(SysUser::getRealName, keyword))
                        .orderByAsc(SysUser::getUsername));
        p.getRecords().forEach(u -> u.setPasswordHash(null));
        return PageResult.of(p);
    }

    @Transactional
    public SysUser createUser(UserDTO dto) {
        Long exists = userMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, dto.getUsername()));
        if (exists != null && exists > 0) {
            throw BizException.conflict("用户名已存在：" + dto.getUsername());
        }
        SysUser user = new SysUser();
        user.setUserId(Ids.id("U"));
        user.setUsername(dto.getUsername());
        user.setPasswordHash(passwordEncoder.encode(
                StringUtils.hasText(dto.getPassword()) ? dto.getPassword() : "sdp@123456"));
        user.setRealName(dto.getRealName());
        user.setDept(dto.getDept());
        user.setEmail(dto.getEmail());
        user.setStatus("启用");
        user.setPwdFailCount(0);
        user.setCreateTime(LocalDateTime.now());
        user.setUpdateTime(LocalDateTime.now());
        userMapper.insert(user);
        assignRoles(user.getUserId(), dto.getRoleIds());
        auditService.record("system", "user_create", user.getUserId(), "创建用户：" + user.getUsername());
        user.setPasswordHash(null);
        return user;
    }

    @Transactional
    public void updateStatus(String userId, String status) {
        SysUser user = requireUser(userId);
        user.setStatus(status);
        user.setUpdateTime(LocalDateTime.now());
        userMapper.updateById(user);
        auditService.record("system", "user_status", userId, "用户状态改为：" + status);
    }

    @Transactional
    public void resetPassword(String userId, String password) {
        if (!StringUtils.hasText(password) || password.length() < 6) {
            throw BizException.badRequest("密码长度至少 6 位");
        }
        SysUser user = requireUser(userId);
        SysUser update = new SysUser();
        update.setUserId(user.getUserId());
        update.setPasswordHash(passwordEncoder.encode(password));
        update.setPwdFailCount(0);
        userMapper.updateById(update);
        auditService.record("system", "user_password", userId, "重置密码：" + user.getUsername());
    }

    @Transactional
    public void assignRoles(String userId, List<String> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        userRoleMapper.delete(new LambdaQueryWrapper<SysUserRole>().eq(SysUserRole::getUserId, userId));
        for (String roleId : roleIds) {
            SysUserRole ur = new SysUserRole();
            ur.setUserId(userId);
            ur.setRoleId(roleId);
            ur.setGrantTime(LocalDateTime.now());
            userRoleMapper.insert(ur);
        }
    }

    public List<SysRole> roles() {
        List<SysRole> roles = roleMapper.selectList(new LambdaQueryWrapper<SysRole>()
                .orderByAsc(SysRole::getRoleCode));
        roles.forEach(r -> r.setPermissions(roleMapper.selectPermCodes(r.getRoleId())));
        return roles;
    }

    public List<String> userRoles(String userId) {
        return roleMapper.selectByUserId(userId).stream().map(SysRole::getRoleId).toList();
    }

    public List<SysPermission> permissions() {
        return permissionMapper.selectList(new LambdaQueryWrapper<SysPermission>()
                .orderByAsc(SysPermission::getPermCode));
    }

    @Transactional
    public void updateRolePermissions(String roleId, List<String> permIds) {
        SysRole role = roleMapper.selectById(roleId);
        if (role == null) {
            throw BizException.notFound("角色不存在：" + roleId);
        }
        if (role.getBuiltIn() != null && role.getBuiltIn() == 1 && "ROLE_ADMIN".equals(role.getRoleCode())) {
            throw BizException.forbidden("内置管理员角色权限不可修改");
        }
        rolePermissionMapper.delete(new LambdaQueryWrapper<SysRolePermission>()
                .eq(SysRolePermission::getRoleId, roleId));
        for (String permId : permIds) {
            SysRolePermission rp = new SysRolePermission();
            rp.setRoleId(roleId);
            rp.setPermId(permId);
            rolePermissionMapper.insert(rp);
        }
        auditService.record("system", "role_permission", roleId,
                "更新角色权限，共 " + permIds.size() + " 项");
    }

    private SysUser requireUser(String userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.notFound("用户不存在：" + userId);
        }
        return user;
    }
}
