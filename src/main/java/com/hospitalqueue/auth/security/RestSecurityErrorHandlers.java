package com.hospitalqueue.auth.security;

import java.io.IOException;
import java.time.Instant;

import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import com.hospitalqueue.common.web.RequestIdFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Answers requests that security rejects before they reach a controller, using the same JSON error shape as the rest of the
 * API: 401 {@code UNAUTHENTICATED} when the caller is not signed in (or the token is invalid or expired) and 403
 * {@code FORBIDDEN} when the caller is signed in but not allowed. The JSON is written by hand from fixed texts, so nothing the
 * caller sent can end up in the response.
 */
@Component
public class RestSecurityErrorHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
            throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        write(response, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication is required");
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException exception)
            throws IOException {
        write(response, HttpStatus.FORBIDDEN, "FORBIDDEN", "You are not allowed to do this");
    }

    private static void write(HttpServletResponse response, HttpStatus status, String code, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        StringBuilder json = new StringBuilder("{\"code\":\"").append(code)
                .append("\",\"message\":\"").append(message)
                .append("\",\"timestamp\":\"").append(Instant.now()).append('"');
        if (requestId != null) {
            json.append(",\"requestId\":\"").append(requestId.replace("\\", "").replace("\"", "")).append('"');
        }
        json.append(",\"details\":{}}");
        response.getWriter().write(json.toString());
    }
}
