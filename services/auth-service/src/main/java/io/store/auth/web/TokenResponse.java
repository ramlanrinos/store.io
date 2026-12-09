package io.store.auth.web;

import io.store.auth.token.IssuedTokens;
import io.swagger.v3.oas.annotations.media.Schema;

/** Result of login and refresh. */
public record TokenResponse(
        @Schema(description = "RS256 JWT, valid for expiresIn seconds") String accessToken,
        @Schema(example = "Bearer") String tokenType,
        @Schema(example = "900", description = "Access token lifetime in seconds") long expiresIn,
        @Schema(description = "Opaque token, valid 7 days, single use (rotated on refresh)") String refreshToken) {

    public static TokenResponse from(IssuedTokens tokens) {
        return new TokenResponse(tokens.accessToken().value(), "Bearer", tokens.accessToken().expiresInSeconds(),
                tokens.refreshToken());
    }
}
