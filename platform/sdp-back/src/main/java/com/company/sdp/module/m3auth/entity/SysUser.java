package com.company.sdp.module.m3auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_user")
public class SysUser {

    @TableId(type = IdType.INPUT)
    private String userId;
    private String username;
    private String passwordHash;
    private String realName;
    private String dept;
    private String email;
    private String status;
    private String ssoSubject;
    private LocalDateTime lastLoginTime;
    private Integer pwdFailCount;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    @TableLogic
    private Integer isDeleted;
}
