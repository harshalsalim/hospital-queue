package com.hospitalqueue.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.hospitalqueue.auth.entity.AppUser;
import com.hospitalqueue.auth.entity.Role;
import com.hospitalqueue.auth.repository.AppUserRepository;

/** Unit tests for {@link AdminBootstrap}: when the first system admin is created and when it is not. */
@ExtendWith(MockitoExtension.class)
class AdminBootstrapTest {

    private static final String STRONG_PASSWORD = "a-long-enough-password";

    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @Mock
    private AppUserRepository userRepository;

    private AdminBootstrap bootstrap(String email, String password) {
        return new AdminBootstrap(userRepository, encoder, email, password);
    }

    @Test
    void createsTheFirstSystemAdminWithAHashedPasswordAndALowerCaseEmail() {
        when(userRepository.existsByRole(Role.SYSTEM_ADMIN)).thenReturn(false);

        bootstrap("  Admin@Example.Test ", STRONG_PASSWORD).run(null);

        ArgumentCaptor<AppUser> saved = ArgumentCaptor.forClass(AppUser.class);
        verify(userRepository).save(saved.capture());
        assertThat(saved.getValue().getRole()).isEqualTo(Role.SYSTEM_ADMIN);
        assertThat(saved.getValue().getEmail()).isEqualTo("admin@example.test");
        assertThat(saved.getValue().getPasswordHash()).isNotEqualTo(STRONG_PASSWORD);
        assertThat(encoder.matches(STRONG_PASSWORD, saved.getValue().getPasswordHash())).isTrue();
        assertThat(saved.getValue().getHospitalId()).isNull();
    }

    @Test
    void doesNothingWhenNothingIsConfigured() {
        bootstrap("", "").run(null);
        bootstrap("  ", "  ").run(null);

        verify(userRepository, never()).save(any(AppUser.class));
        verify(userRepository, never()).existsByRole(any(Role.class));
    }

    @Test
    void doesNothingWhenASystemAdminAlreadyExists() {
        when(userRepository.existsByRole(Role.SYSTEM_ADMIN)).thenReturn(true);

        bootstrap("admin@example.test", STRONG_PASSWORD).run(null);

        verify(userRepository, never()).save(any(AppUser.class));
    }

    @Test
    void refusesToStartWhenOnlyOneSettingIsGiven() {
        assertThatThrownBy(() -> bootstrap("admin@example.test", "").run(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> bootstrap("", STRONG_PASSWORD).run(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refusesToStartWithAPasswordShorterThanTwelveCharacters() {
        assertThatThrownBy(() -> bootstrap("admin@example.test", "short-pass1").run(null))
                .isInstanceOf(IllegalStateException.class);

        verify(userRepository, never()).save(any(AppUser.class));
    }
}
