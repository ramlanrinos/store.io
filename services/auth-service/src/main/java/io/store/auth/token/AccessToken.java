package io.store.auth.token;

/** A signed JWT and how many seconds it stays valid. */
public record AccessToken(String value, long expiresInSeconds) {
}
