package io.store.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** First admin account, from INITIAL_ADMIN_EMAIL and INITIAL_ADMIN_PASSWORD. Both optional; blank means "not set". */
@ConfigurationProperties(prefix = "app.initial-admin")
public record AdminProperties(String email, String password) {

    public boolean emailSet() {
        return email != null && !email.isBlank();
    }

    public boolean passwordSet() {
        return password != null && !password.isBlank();
    }
}
