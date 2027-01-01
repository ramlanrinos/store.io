package io.store.auth.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

class UserServiceTest {

    private UserRepository users;
    private final PasswordEncoder encoder = spy(new BCryptPasswordEncoder());
    private UserService service;

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        service = new UserService(users, encoder);
        when(users.saveAndFlush(any(User.class))).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void registersACustomerWithLowerCaseEmailAndHashedPassword() {
        User user = service.registerCustomer("Alice@Example.COM", "secret123");

        assertThat(user.getEmail()).isEqualTo("alice@example.com");
        assertThat(user.getRole()).isEqualTo(Role.CUSTOMER);
        assertThat(user.getPasswordHash()).isNotEqualTo("secret123").startsWith("$2");
        assertThat(encoder.matches("secret123", user.getPasswordHash())).isTrue();
        assertThat(user.getId()).isNotNull();
    }

    @Test
    void rejectsAnEmailThatAlreadyExists() {
        when(users.existsByEmail("alice@example.com")).thenReturn(true);

        assertThatThrownBy(() -> service.registerCustomer("ALICE@example.com", "secret123"))
                .isInstanceOf(EmailAlreadyUsedException.class);
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void mapsAConcurrentDuplicateToTheSameException() {
        when(users.saveAndFlush(any(User.class))).thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThatThrownBy(() -> service.registerCustomer("bob@example.com", "secret123"))
                .isInstanceOf(EmailAlreadyUsedException.class);
    }

    @Test
    void authenticatesWithTheRightPasswordIgnoringEmailCase() {
        User stored = new User("alice@example.com", encoder.encode("secret123"), Role.CUSTOMER);
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(stored));

        assertThat(service.authenticate("Alice@Example.com", "secret123")).isSameAs(stored);
    }

    @Test
    void wrongPasswordIsRejected() {
        User stored = new User("alice@example.com", encoder.encode("secret123"), Role.CUSTOMER);
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> service.authenticate("alice@example.com", "wrong-pass1"))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void aLockedAccountWithTheRightPasswordIsRefusedAsLocked() {
        User stored = new User("alice@example.com", encoder.encode("secret123"), Role.CUSTOMER);
        stored.setStatus(AccountStatus.LOCKED);
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> service.authenticate("alice@example.com", "secret123"))
                .isInstanceOf(AccountLockedException.class);
    }

    @Test
    void aLockedAccountWithAWrongPasswordLooksLikeAnyWrongPassword() {
        User stored = new User("alice@example.com", encoder.encode("secret123"), Role.CUSTOMER);
        stored.setStatus(AccountStatus.LOCKED);
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> service.authenticate("alice@example.com", "wrong-pass1"))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void unknownEmailStillRunsAPasswordCheckSoTimingDoesNotLeak() {
        when(users.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.authenticate("nobody@example.com", "secret123"))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(encoder, times(1)).matches(eq("secret123"), anyString());
    }

    @Test
    void aPasswordOverTheBcryptLimitIsRejectedWithoutHashing() {
        assertThatThrownBy(() -> service.authenticate("alice@example.com", "x".repeat(73)))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(encoder, never()).matches(anyString(), anyString());
    }

    @Test
    void createAdminIfAbsentCreatesAnAdminWithLowerCaseEmail() {
        boolean created = service.createAdminIfAbsent("Admin@Example.com", "adminpass1");

        assertThat(created).isTrue();
        org.mockito.ArgumentCaptor<User> saved = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getRole()).isEqualTo(Role.ADMIN);
        assertThat(saved.getValue().getEmail()).isEqualTo("admin@example.com");
        assertThat(saved.getValue().getPasswordHash()).isNotEqualTo("adminpass1");
    }

    @Test
    void createAdminIfAbsentLeavesAnExistingUserAlone() {
        when(users.existsByEmail("admin@example.com")).thenReturn(true);

        boolean created = service.createAdminIfAbsent("admin@example.com", "adminpass1");

        assertThat(created).isFalse();
        verify(users, never()).saveAndFlush(any(User.class));
    }
}
