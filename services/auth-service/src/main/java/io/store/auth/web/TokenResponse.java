package io.store.auth.web;

import io.store.auth.token.AccessToken;

/** Login result. A refresh token field is added in the next task. */
public record TokenResponse(String accessToken, String tokenType, long expiresIn) {

    public static TokenResponse from(AccessToken token) {
        return new TokenResponse(token.value(), "Bearer", token.expiresInSeconds());
    }
}
