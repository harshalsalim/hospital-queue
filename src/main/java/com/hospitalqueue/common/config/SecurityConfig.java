package com.hospitalqueue.common.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.hospitalqueue.auth.security.JwtAuthenticationFilter;
import com.hospitalqueue.auth.security.JwtService;
import com.hospitalqueue.auth.security.RestSecurityErrorHandlers;

/**
 * Web security: stateless, token based.
 *
 * <p>Requests carrying a valid access token are signed in. For now only {@code GET /api/auth/me} requires a signed-in user;
 * <b>every other endpoint is still open</b> so the existing flows keep working while accounts and tokens are introduced. The
 * next stage replaces the last line with real role and ownership rules. Never deploy while that line says
 * {@code permitAll}.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain apiFilterChain(HttpSecurity http, JwtService jwtService, RestSecurityErrorHandlers errorHandlers)
            throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(errorHandlers)
                        .accessDeniedHandler(errorHandlers))
                .addFilterBefore(new JwtAuthenticationFilter(jwtService), UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/me").authenticated()
                        .anyRequest().permitAll());   // TEMPORARY: replaced by role rules in the next stage
        return http.build();
    }

    /** BCrypt password hashing; the strength (work factor) is lowered only in tests to keep them fast. */
    @Bean
    PasswordEncoder passwordEncoder(@Value("${app.auth.bcrypt-strength:12}") int strength) {
        return new BCryptPasswordEncoder(strength);
    }

    /**
     * Passwords are checked by AuthService, not by Spring's built-in form login, so this user store is intentionally empty.
     * Defining it also stops Spring Boot from creating a default user with a random password at every start.
     */
    @Bean
    UserDetailsService emptyUserDetailsService() {
        return username -> {
            throw new UsernameNotFoundException("Passwords are checked by AuthService");
        };
    }
}
