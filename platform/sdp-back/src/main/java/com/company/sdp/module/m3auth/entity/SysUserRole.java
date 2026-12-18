package com.company.sdp.module.m3auth.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_user_role")
public class SysUserRole {

    private String userId;
    private String roleId;
    private LocalDateTime grantTime;
}
