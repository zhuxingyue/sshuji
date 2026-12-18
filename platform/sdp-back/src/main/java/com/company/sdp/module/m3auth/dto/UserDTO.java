package com.company.sdp.module.m3auth.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

@Data
public class UserDTO {

    @NotBlank(message = "用户名不能为空")
    private String username;
    @NotBlank(message = "姓名不能为空")
    private String realName;
    private String password;
    private String dept;
    private String email;
    private List<String> roleIds;
}
