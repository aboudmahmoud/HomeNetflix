package app.nexus.identity.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

import app.nexus.common.error.ErrorCode;
import app.nexus.common.error.ProblemWriter;
import app.nexus.identity.Role;
import app.nexus.identity.internal.TokenService;
import app.nexus.system.SettingsService;

/**
 * Default-deny HTTP security. Stateless: every request is authenticated from its token; no server-side sessions.
 * See docs/05-security.md.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, TokenService tokenService, SettingsService settings,
                                            ProblemWriter problemWriter) throws Exception {
        http
                .csrf(csrf -> csrf.disable()) // replaced by the X-Requested-With check for cookie auth (AccessTokenFilter)
                .cors(cors -> cors.disable()) // same-origin only; no cross-origin access is ever granted
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .requestCache(cache -> cache.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .frameOptions(frame -> frame.deny()))
                .addFilterBefore(new AccessTokenFilter(tokenService, problemWriter), AuthorizationFilter.class)
                .addFilterBefore(new AdminNetworkFilter(settings, problemWriter), AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/system/info", "/api/v1/system/health", "/api/v1/openapi.json").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/system/setup", "/api/v1/auth/login").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/api/v1/admin/**").hasRole(Role.ADMIN.name())
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, ex) ->
                                problemWriter.write(response, ErrorCode.UNAUTHORIZED, "Authentication required."))
                        .accessDeniedHandler((request, response, ex) ->
                                problemWriter.write(response, ErrorCode.FORBIDDEN, "You do not have permission for this action.")));
        return http.build();
    }

    /**
     * Authentication happens only through {@link AccessTokenFilter}. Declaring this bean stops Spring Boot from
     * creating its default in-memory user with a generated password.
     */
    @Bean
    AuthenticationManager noAuthenticationManager() {
        return authentication -> {
            throw new ProviderNotFoundException("Authentication is performed by AccessTokenFilter");
        };
    }
}
