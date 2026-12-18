package com.company.sdp.module.m3auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.company.sdp.module.m3auth.entity.SysUser;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface UserMapper extends BaseMapper<SysUser> {

    @Select("SELECT r.role_code FROM sys_role r JOIN sys_user_role ur ON ur.role_id = r.role_id WHERE ur.user_id = #{userId}")
    List<String> selectRoleCodes(String userId);

    @Select("SELECT DISTINCT p.perm_code FROM sys_permission p "
            + "JOIN sys_role_permission rp ON rp.perm_id = p.perm_id "
            + "JOIN sys_user_role ur ON ur.role_id = rp.role_id WHERE ur.user_id = #{userId}")
    List<String> selectPermCodes(String userId);
}
