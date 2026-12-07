package io.store.auth.user;

import java.util.Locale;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    /** Public registration. The role is always CUSTOMER; it is never taken from the request. */
    @Transactional
    public User registerCustomer(String email, String rawPassword) {
        String normalizedEmail = email.toLowerCase(Locale.ROOT);
        if (users.existsByEmail(normalizedEmail)) {
            throw new EmailAlreadyUsedException();
        }
        User user = new User(normalizedEmail, passwordEncoder.encode(rawPassword), Role.CUSTOMER);
        try {
            // Flush now so the unique index reports a concurrent duplicate here, not at commit time.
            return users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw new EmailAlreadyUsedException();
        }
    }
}
