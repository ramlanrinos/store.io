package io.store.auth.web;

import java.util.UUID;

import io.store.auth.user.Role;
import io.store.auth.user.User;

/** What the API returns about a user. Never includes the password or its hash. */
public record UserResponse(UUID id, String email, Role role) {

    public static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getEmail(), user.getRole());
    }
}
