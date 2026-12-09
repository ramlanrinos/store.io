package io.store.auth.user;

/** Wrong email or wrong password. Deliberately one message for both, so callers cannot tell which. */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException() {
        super("Email or password is incorrect.");
    }
}
