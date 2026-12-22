package com.bulkEmail.security;

import com.bulkEmail.common.enums.Role;

public record AuthUser(String id, String email, Role role) {
    public boolean isAdmin() {
        return role == Role.SYSTEM_ADMIN;
    }
}
