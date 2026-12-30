package io.store.payment.web;

import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;

/** The customer is whoever the verified token says (subject = Auth's user id, a UUID). Never an id from the request. */
final class CurrentCustomer {

    private CurrentCustomer() {
    }

    static UUID id(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new InvalidSubjectException();
        }
    }

    /** A token that Auth could not have issued: its subject is not a user id (UUID). */
    static final class InvalidSubjectException extends RuntimeException {
        InvalidSubjectException() {
            super("The token has no valid subject.");
        }
    }
}
