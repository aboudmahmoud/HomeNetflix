package app.nexus.identity.security;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.filter.OncePerRequestFilter;

import app.nexus.common.error.ErrorCode;
import app.nexus.common.error.ProblemWriter;
import app.nexus.common.web.ClientAddress;
import app.nexus.system.SettingsService;

/**
 * When {@value #SETTING_KEY} is on (the default), {@code /api/v1/admin/**} only answers requests from the host
 * itself: the desktop app is the admin console, and a stolen admin token is useless from another machine.
 */
public class AdminNetworkFilter extends OncePerRequestFilter {

    public static final String SETTING_KEY = "security.adminLocalhostOnly";
    static final String ADMIN_PREFIX = "/api/v1/admin/";

    private final SettingsService settings;
    private final ProblemWriter problemWriter;

    public AdminNetworkFilter(SettingsService settings, ProblemWriter problemWriter) {
        this.settings = settings;
        this.problemWriter = problemWriter;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(ADMIN_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean localhostOnly = settings.get(SETTING_KEY, Boolean.class).orElse(Boolean.TRUE);
        if (localhostOnly && !ClientAddress.isLoopback(request)) {
            problemWriter.write(response, ErrorCode.ADMIN_LOCALHOST_ONLY,
                    "Administration is only allowed from the server PC. This can be changed in the server settings.");
            return;
        }
        chain.doFilter(request, response);
    }
}
