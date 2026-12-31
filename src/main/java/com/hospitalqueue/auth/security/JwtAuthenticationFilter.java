package com.hospitalqueue.auth.security;

import java.io.IOException;

import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Signs a request in when it carries a valid {@code Authorization: Bearer <access token>} header.
 *
 * <p>An invalid, forged or expired token does not stop the request here: the request simply stays anonymous, and the
 * security rules decide whether anonymous callers may reach the endpoint (if not, they get 401 JSON). The token is never
 * logged. This filter is created inside the security configuration and is deliberately NOT a Spring bean, so the servlet
 * container does not register it a second time outside the security chain.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;

    public JwtAuthenticationFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            String token = header.substring(BEARER_PREFIX.length()).trim();
            try {
                AuthenticatedUser user = jwtService.verify(token);
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(user.toAuthentication());
                SecurityContextHolder.setContext(context);
            } catch (JwtService.InvalidTokenException invalid) {
                SecurityContextHolder.clearContext();
            }
        }
        chain.doFilter(request, response);
    }
}
