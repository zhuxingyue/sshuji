package com.company.sdp.module.m3auth.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("sys_role_permission")
public class SysRolePermission {

    private String roleId;
    private String permId;
}
