package io.store.auth.token;

/** The refresh token is unknown, expired, revoked or reused. One message for all cases on purpose. */
public class InvalidRefreshTokenException extends RuntimeException {

    public InvalidRefreshTokenException() {
        super("Refresh token is invalid or expired.");
    }
}
