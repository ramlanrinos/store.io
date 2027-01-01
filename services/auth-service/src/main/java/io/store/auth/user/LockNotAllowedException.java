package io.store.auth.user;

/** An admin tried to lock themselves or another admin (ADR-0010). The message says which. */
public class LockNotAllowedException extends RuntimeException {

    public LockNotAllowedException(String message) {
        super(message);
    }
}
