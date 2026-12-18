package com.company.sdp.module.m3auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("sys_permission")
public class SysPermission {

    @TableId(type = IdType.INPUT)
    private String permId;
    private String permCode;
    private String permName;
    private String permType;
    private String parentId;
    private String dataScope;
}
