package app.nexus.identity.security;

import java.io.IOException;
import java.util.List;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import app.nexus.common.error.ErrorCode;
import app.nexus.common.error.ProblemWriter;
import app.nexus.common.web.ClientAddress;
import app.nexus.identity.NexusPrincipal;
import app.nexus.identity.NexusPrincipal.CredentialSource;
import app.nexus.identity.internal.TokenService;

/**
 * Authenticates requests carrying {@code Authorization: Bearer <token>} (native clients) or the
 * {@value #SESSION_COOKIE} cookie (web app). An invalid or missing token leaves the request anonymous; the
 * authorization rules then decide whether that is acceptable for the endpoint.
 *
 * <p>Cookie-authenticated state-changing requests must also send {@code X-Requested-With: nexus}. Browsers do not
 * allow other sites to set that header without a CORS preflight, which this server never approves.
 */
public class AccessTokenFilter extends OncePerRequestFilter {

    public static final String SESSION_COOKIE = "nexus_session";
    public static final String CSRF_HEADER = "X-Requested-With";
    public static final String CSRF_HEADER_VALUE = "nexus";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final TokenService tokenService;
    private final ProblemWriter problemWriter;

    public AccessTokenFilter(TokenService tokenService, ProblemWriter problemWriter) {
        this.tokenService = tokenService;
        this.problemWriter = problemWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        String token = null;
        CredentialSource source = null;
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            token = header.substring(7).strip();
            source = CredentialSource.BEARER;
        } else {
            String cookie = sessionCookie(request);
            if (cookie != null) {
                token = cookie;
                source = CredentialSource.COOKIE;
            }
        }

        if (token != null) {
            var principal = tokenService.authenticate(token, source, ClientAddress.of(request));
            if (principal.isPresent()) {
                if (source == CredentialSource.COOKIE && !SAFE_METHODS.contains(request.getMethod())
                        && !CSRF_HEADER_VALUE.equals(request.getHeader(CSRF_HEADER))) {
                    problemWriter.write(response, ErrorCode.CSRF_HEADER_MISSING,
                            "Missing " + CSRF_HEADER + " header.");
                    return;
                }
                setAuthentication(principal.get());
            }
        }
        chain.doFilter(request, response);
    }

    private static void setAuthentication(NexusPrincipal principal) {
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority(principal.role().authority())));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
    }

    private static String sessionCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (SESSION_COOKIE.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
