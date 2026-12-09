package io.store.auth.user;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.store.auth.config.AdminProperties;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

class AdminSeederTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
    }

    private AdminSeeder seeder(String email, String password) {
        return new AdminSeeder(new AdminProperties(email, password), userService, validator);
    }

    @Test
    void doesNothingWhenBothSettingsAreEmpty() {
        seeder("", "").run(null);
        seeder(null, null).run(null);

        verifyNoInteractions(userService);
    }

    @Test
    void failsWhenOnlyTheEmailIsSet() {
        assertThatThrownBy(() -> seeder("admin@example.com", "").run(null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("both");
        verifyNoInteractions(userService);
    }

    @Test
    void failsWhenOnlyThePasswordIsSet() {
        assertThatThrownBy(() -> seeder("", "adminpass1").run(null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("both");
        verifyNoInteractions(userService);
    }

    @Test
    void failsOnAWeakPasswordWithoutRevealingIt() {
        assertThatThrownBy(() -> seeder("admin@example.com", "onlyletters").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("password")
                .hasMessageNotContaining("onlyletters");
        verify(userService, never()).createAdminIfAbsent("admin@example.com", "onlyletters");
    }

    @Test
    void failsOnAnInvalidEmail() {
        assertThatThrownBy(() -> seeder("not-an-email", "adminpass1").run(null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("email");
        verifyNoInteractions(userService);
    }

    @Test
    void createsTheAdminWhenSettingsAreValid() {
        when(userService.createAdminIfAbsent("Admin@Example.com", "adminpass1")).thenReturn(true);

        seeder("Admin@Example.com", "adminpass1").run(null);

        verify(userService).createAdminIfAbsent("Admin@Example.com", "adminpass1");
    }

    @Test
    void doesNotFailWhenTheUserAlreadyExists() {
        when(userService.createAdminIfAbsent("admin@example.com", "adminpass1")).thenReturn(false);

        assertThatCode(() -> seeder("admin@example.com", "adminpass1").run(null)).doesNotThrowAnyException();

        verify(userService).createAdminIfAbsent("admin@example.com", "adminpass1");
    }
}
