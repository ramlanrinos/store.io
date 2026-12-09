package io.store.auth.token;

/** An access token together with the refresh token that can renew it. */
public record IssuedTokens(AccessToken accessToken, String refreshToken) {
}
