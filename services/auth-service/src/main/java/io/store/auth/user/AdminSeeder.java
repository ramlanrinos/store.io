package io.store.auth.user;

import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import io.store.auth.config.AdminProperties;
import io.store.auth.web.RegisterRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

/**
 * Creates the first ADMIN at start-up from the environment. Public registration can only create CUSTOMERs, so
 * this is the one way to get the first admin. It never changes or promotes an existing account.
 */
@Component
public class AdminSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminSeeder.class);

    private final AdminProperties properties;
    private final UserService userService;
    private final Validator validator;

    public AdminSeeder(AdminProperties properties, UserService userService, Validator validator) {
        this.properties = properties;
        this.userService = userService;
        this.validator = validator;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.emailSet() && !properties.passwordSet()) {
            log.info("No initial admin configured (INITIAL_ADMIN_EMAIL and INITIAL_ADMIN_PASSWORD are empty).");
            return;
        }
        if (!properties.emailSet() || !properties.passwordSet()) {
            throw new IllegalStateException(
                    "Set both INITIAL_ADMIN_EMAIL and INITIAL_ADMIN_PASSWORD, or neither.");
        }
        // Same rules as public registration, so an admin password is never weaker than a customer's.
        Set<ConstraintViolation<RegisterRequest>> problems =
                validator.validate(new RegisterRequest(properties.email(), properties.password()));
        if (!problems.isEmpty()) {
            // Only the field and the rule are reported, never the value (it would leak the password).
            String details = problems.stream()
                    .map(v -> v.getPropertyPath() + " " + v.getMessage())
                    .sorted().reduce((a, b) -> a + "; " + b).orElse("");
            throw new IllegalStateException("Initial admin settings are invalid: " + details);
        }
        if (userService.createAdminIfAbsent(properties.email(), properties.password())) {
            log.info("Created initial admin {}", properties.email().toLowerCase());
        } else {
            log.info("A user with email {} already exists; initial admin not changed.",
                    properties.email().toLowerCase());
        }
    }
}
