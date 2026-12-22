package com.bulkEmail.security;

import com.bulkEmail.common.exceptions.ApiException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public final class SecurityUtils {
    private SecurityUtils() {
    }

    public static AuthUser currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthUser user)) {
            throw ApiException.unauthorized("Not authenticated");
        }
        return user;
    }

    public static String currentUserIdOrNull() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthUser u ? u.id() : null;
    }

    /** Ownership rule: admins can access everything; others only their own resources. */
    public static void assertOwnerOrAdmin(String ownerId) {
        AuthUser user = currentUser();
        if (!user.isAdmin() && !user.id().equals(ownerId)) {
            throw ApiException.forbidden("You do not have access to this resource");
        }
    }
}
