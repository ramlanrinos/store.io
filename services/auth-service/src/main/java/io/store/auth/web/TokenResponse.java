package io.store.auth.web;

import io.store.auth.token.IssuedTokens;

/** Result of login and refresh. */
public record TokenResponse(String accessToken, String tokenType, long expiresIn, String refreshToken) {

    public static TokenResponse from(IssuedTokens tokens) {
        return new TokenResponse(tokens.accessToken().value(), "Bearer", tokens.accessToken().expiresInSeconds(),
                tokens.refreshToken());
    }
}
