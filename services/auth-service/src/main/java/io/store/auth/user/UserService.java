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
        return create(email, rawPassword, Role.CUSTOMER);
    }

    /**
     * Creates an ADMIN unless a user with this email already exists. An existing account is never changed or
     * promoted. Used only by the start-up seed. Returns true if an admin was created.
     */
    @Transactional
    public boolean createAdminIfAbsent(String email, String rawPassword) {
        try {
            create(email, rawPassword, Role.ADMIN);
            return true;
        } catch (EmailAlreadyUsedException e) {
            return false;
        }
    }

    private User create(String email, String rawPassword, Role role) {
        String normalizedEmail = email.toLowerCase(Locale.ROOT);
        if (users.existsByEmail(normalizedEmail)) {
            throw new EmailAlreadyUsedException();
        }
        User user = new User(normalizedEmail, passwordEncoder.encode(rawPassword), role);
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
        // Only after the password is right, so nobody can find out which emails are locked without the password.
        if (user.get().isLocked()) {
            throw new AccountLockedException();
        }
        return user.get();
    }
}
