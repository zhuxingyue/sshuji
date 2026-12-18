package com.company.sdp.security;

import com.company.sdp.common.BizException;
import com.company.sdp.common.ErrorCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public final class SecurityUtils {

    private SecurityUtils() {
    }

    public static UserPrincipal currentOrNull() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof UserPrincipal p)) {
            return null;
        }
        return p;
    }

    public static UserPrincipal current() {
        UserPrincipal p = currentOrNull();
        if (p == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return p;
    }

    public static String userId() {
        return current().getUserId();
    }

    public static boolean hasPermission(String perm) {
        UserPrincipal p = currentOrNull();
        return p != null && (p.getPermissions().contains(perm) || p.getRoles().contains("ROLE_ADMIN"));
    }

    public static boolean hasRole(String roleCode) {
        UserPrincipal p = currentOrNull();
        return p != null && p.getRoles().contains(roleCode);
    }

    /** 管理者：拥有全部权限，且不受「仅本人创建的数据」限制。 */
    public static boolean isAdmin() {
        return hasRole("ROLE_ADMIN");
    }

    /** 数据归属校验：本人创建的数据或管理者可操作，否则 403。 */
    public static void assertOwnerOrAdmin(String ownerId, String message) {
        if (isAdmin()) {
            return;
        }
        if (ownerId == null || !ownerId.equals(userId())) {
            throw BizException.forbidden(message);
        }
    }
}
