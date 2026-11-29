package app.nexus.identity.web;

import java.time.Duration;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;

import app.nexus.identity.internal.AuthService.SessionResult;
import app.nexus.identity.internal.Platform;
import app.nexus.identity.security.AccessTokenFilter;
import app.nexus.identity.web.IdentityDtos.DeviceResponse;
import app.nexus.identity.web.IdentityDtos.SessionResponse;
import app.nexus.identity.web.IdentityDtos.UserResponse;

/**
 * Builds sign-in responses. Native clients get the token in the body; the web app gets it only as an HttpOnly,
 * SameSite=Strict cookie so page scripts (and therefore XSS) can never read it.
 */
final class SessionResponses {

    private static final Duration COOKIE_MAX_AGE = Duration.ofDays(90);

    private SessionResponses() {
    }

    static ResponseEntity<SessionResponse> of(SessionResult result, HttpStatus status, HttpServletRequest request) {
        boolean web = result.device().getPlatform() == Platform.WEB;
        String raw = result.token().rawToken();
        SessionResponse body = new SessionResponse(web ? null : raw, "Bearer",
                UserResponse.of(result.user()), DeviceResponse.of(result.device(), List.of(result.user().getUsername())));
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
        if (web) {
            builder.header(HttpHeaders.SET_COOKIE, sessionCookie(raw, COOKIE_MAX_AGE, request).toString());
        }
        return builder.body(body);
    }

    static ResponseCookie clearedCookie(HttpServletRequest request) {
        return sessionCookie("", Duration.ZERO, request);
    }

    private static ResponseCookie sessionCookie(String value, Duration maxAge, HttpServletRequest request) {
        return ResponseCookie.from(AccessTokenFilter.SESSION_COOKIE, value)
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Strict")
                .path("/")
                .maxAge(maxAge)
                .build();
    }
}
