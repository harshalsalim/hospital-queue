package com.hospitalqueue.auth.security;

import java.util.List;
import java.util.UUID;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import com.hospitalqueue.auth.entity.Role;

/**
 * Who is making the request, as proven by a valid access token. Also what {@code GET /api/auth/me} returns.
 *
 * @param userId     the login account
 * @param role       the kind of account
 * @param hospitalId hospital of a hospital admin or doctor, otherwise null
 * @param pharmacyId pharmacy of pharmacy staff, otherwise null
 * @param patientId  patient record of a patient, otherwise null
 * @param doctorId   doctor record of a doctor, otherwise null
 */
public record AuthenticatedUser(UUID userId, Role role, UUID hospitalId, UUID pharmacyId, UUID patientId, UUID doctorId) {

    /** The Spring Security authentication for this user, with one authority named {@code ROLE_<role>}. */
    public Authentication toAuthentication() {
        return UsernamePasswordAuthenticationToken.authenticated(this, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role.name())));
    }
}
