package com.company.sdp.module.m3auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.company.sdp.module.m3auth.entity.SysRole;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface RoleMapper extends BaseMapper<SysRole> {

    @Select("SELECT r.* FROM sys_role r JOIN sys_user_role ur ON ur.role_id = r.role_id WHERE ur.user_id = #{userId}")
    List<SysRole> selectByUserId(String userId);

    @Select("SELECT p.perm_code FROM sys_permission p JOIN sys_role_permission rp ON rp.perm_id = p.perm_id WHERE rp.role_id = #{roleId}")
    List<String> selectPermCodes(String roleId);
}
