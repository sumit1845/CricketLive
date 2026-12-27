package com.cricketlive.security;

import com.cricketlive.model.User;
import java.security.Principal;

public record AuthPrincipal(Long userId, String email, String name, User.Role role) implements Principal {
    @Override
    public String getName() {
        return email;
    }

    public boolean isAdmin() {
        return role == User.Role.ADMIN;
    }
}
