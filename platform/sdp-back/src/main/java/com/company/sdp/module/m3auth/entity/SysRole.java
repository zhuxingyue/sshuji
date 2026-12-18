package com.company.sdp.module.m3auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.List;

@Data
@TableName("sys_role")
public class SysRole {

    @TableId(type = IdType.INPUT)
    private String roleId;
    private String roleCode;
    private String roleName;
    private Integer builtIn;
    private String description;

    @TableField(exist = false)
    private List<String> permissions;
}
