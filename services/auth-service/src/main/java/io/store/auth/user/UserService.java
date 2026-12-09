package io.store.auth.user;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    /** Checked when the email is unknown, so "no such user" takes as long as "wrong password". */
    private final String dummyHash;

    public UserService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.dummyHash = passwordEncoder.encode("not-a-real-password-1");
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

    /** Checks email and password. Wrong email and wrong password look the same (and take the same time). */
    @Transactional(readOnly = true)
    public User authenticate(String email, String rawPassword) {
        // Registration never allows more than 72 bytes (BCrypt's limit), so such a password cannot be right.
        if (rawPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new InvalidCredentialsException();
        }
        Optional<User> user = users.findByEmail(email.toLowerCase(Locale.ROOT));
        String hash = user.map(User::getPasswordHash).orElse(dummyHash);
        boolean matches = passwordEncoder.matches(rawPassword, hash);
        if (user.isEmpty() || !matches) {
            throw new InvalidCredentialsException();
        }
        return user.get();
    }
}
