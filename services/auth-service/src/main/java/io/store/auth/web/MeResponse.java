package io.store.auth.web;

/** Who the access token belongs to, read from the verified token (no database call). */
public record MeResponse(String id, String role) {
}
