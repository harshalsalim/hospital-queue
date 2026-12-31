package com.hospitalqueue.auth.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.hospitalqueue.auth.entity.Role;

import jakarta.servlet.FilterChain;

/** Unit tests for {@link JwtAuthenticationFilter}: what the rest of the request sees as "who is signed in". */
class JwtAuthenticationFilterTest {

    private final JwtService jwtService = new JwtService("filter-test-secret-" + "0123456789".repeat(4), "hospital-queue", 15,
            Clock.fixed(Instant.parse("2026-12-29T05:00:00Z"), ZoneOffset.UTC));
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    /** Runs the filter and returns what the code AFTER the filter would see as the signed-in user. */
    private Authentication authenticationSeenAfterFilter(String authorizationHeader, AtomicBoolean chainWasCalled) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (authorizationHeader != null) {
            request.addHeader("Authorization", authorizationHeader);
        }
        AtomicReference<Authentication> seen = new AtomicReference<>();
        FilterChain chain = (req, res) -> {
            chainWasCalled.set(true);
            seen.set(SecurityContextHolder.getContext().getAuthentication());
        };
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        return seen.get();
    }

    private String tokenFor(AuthenticatedUser user) {
        return jwtService.issueAccessToken(user);
    }

    @Test
    void aValidTokenSignsTheRequestIn() throws Exception {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), Role.HOSPITAL_ADMIN, UUID.randomUUID(), null, null, null);
        AtomicBoolean chainCalled = new AtomicBoolean();

        Authentication seen = authenticationSeenAfterFilter("Bearer " + tokenFor(user), chainCalled);

        assertThat(chainCalled).isTrue();
        assertThat(seen).isNotNull();
        assertThat(seen.isAuthenticated()).isTrue();
        assertThat(seen.getPrincipal()).isEqualTo(user);
        assertThat(seen.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_HOSPITAL_ADMIN");
    }

    @Test
    void theBearerWordIsCaseInsensitive() throws Exception {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), Role.SYSTEM_ADMIN, null, null, null, null);

        Authentication seen = authenticationSeenAfterFilter("bearer " + tokenFor(user), new AtomicBoolean());

        assertThat(seen).isNotNull();
    }

    @Test
    void noHeaderLeavesTheRequestAnonymousButContinues() throws Exception {
        AtomicBoolean chainCalled = new AtomicBoolean();

        Authentication seen = authenticationSeenAfterFilter(null, chainCalled);

        assertThat(chainCalled).isTrue();
        assertThat(seen).isNull();
    }

    @Test
    void aForgedOrBrokenTokenLeavesTheRequestAnonymousButContinues() throws Exception {
        for (String header : new String[] {"Bearer not-a-token", "Bearer ", "Bearer a.b.c"}) {
            AtomicBoolean chainCalled = new AtomicBoolean();

            Authentication seen = authenticationSeenAfterFilter(header, chainCalled);

            assertThat(chainCalled).as(header).isTrue();
            assertThat(seen).as(header).isNull();
        }
    }

    @Test
    void anExpiredTokenLeavesTheRequestAnonymous() throws Exception {
        JwtService longAgo = new JwtService("filter-test-secret-" + "0123456789".repeat(4), "hospital-queue", 15,
                Clock.fixed(Instant.parse("2026-12-28T05:00:00Z"), ZoneOffset.UTC));
        String expired = longAgo.issueAccessToken(new AuthenticatedUser(UUID.randomUUID(), Role.SYSTEM_ADMIN, null, null, null, null));

        assertThat(authenticationSeenAfterFilter("Bearer " + expired, new AtomicBoolean())).isNull();
    }

    @Test
    void otherAuthorizationSchemesAreIgnored() throws Exception {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), Role.SYSTEM_ADMIN, null, null, null, null);

        assertThat(authenticationSeenAfterFilter("Basic " + tokenFor(user), new AtomicBoolean())).isNull();
        assertThat(authenticationSeenAfterFilter(tokenFor(user), new AtomicBoolean())).isNull();
    }
}
