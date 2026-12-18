package com.company.sdp.security;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Set;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserPrincipal {

    private String userId;
    private String username;
    private String realName;
    private Set<String> roles;
    private Set<String> permissions;
}
