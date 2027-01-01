package io.store.auth.user;

/** The password was correct but the account is locked. Only raised after the password check (ADR-0010). */
public class AccountLockedException extends RuntimeException {

    public AccountLockedException() {
        super("This account is locked. Please contact support.");
    }
}
