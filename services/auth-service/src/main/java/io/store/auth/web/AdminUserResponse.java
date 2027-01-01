package io.store.auth.web;

import java.time.Instant;
import java.util.UUID;

import io.store.auth.user.AccountStatus;
import io.store.auth.user.Role;
import io.store.auth.user.User;

/** One row of the admin user list. Never includes the password or its hash. */
public record AdminUserResponse(UUID id, String email, Role role, AccountStatus status, Instant createdAt) {

    public static AdminUserResponse from(User user) {
        return new AdminUserResponse(user.getId(), user.getEmail(), user.getRole(), user.getStatus(),
                user.getCreatedAt());
    }
}
