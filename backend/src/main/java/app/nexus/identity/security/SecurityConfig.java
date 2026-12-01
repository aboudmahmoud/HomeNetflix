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
import app.nexus.system.SettingsService;

/**
 * There is no sign-in: the API is open to anyone who can reach the server on the network. What stays in place:
 * library management ({@code /api/v1/admin/**}) is limited to the server PC by default (AdminNetworkFilter), no
 * cross-origin access is ever granted, and outside {@code /api/} only GET/HEAD of the web app is allowed. See docs/05-security.md.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SettingsService settings, ProblemWriter problemWriter)
            throws Exception {
        http
                .csrf(csrf -> csrf.disable()) // no cookies or credentials, so nothing for another site to ride on
                .cors(cors -> cors.disable()) // same-origin only; no cross-origin access is ever granted
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .requestCache(cache -> cache.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .frameOptions(frame -> frame.deny()))
                .addFilterBefore(new AdminNetworkFilter(settings, problemWriter), AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/**", "/error").permitAll()
                        // The web app itself (static files and its page routes): read-only.
                        .requestMatchers(HttpMethod.GET, "/**").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/**").permitAll()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, ex) ->
                                problemWriter.write(response, ErrorCode.FORBIDDEN, "Not available."))
                        .accessDeniedHandler((request, response, ex) ->
                                problemWriter.write(response, ErrorCode.FORBIDDEN, "Not available.")));
        return http.build();
    }

    /** Stops Spring Boot from creating its default in-memory user with a generated password. */
    @Bean
    AuthenticationManager noAuthenticationManager() {
        return authentication -> {
            throw new ProviderNotFoundException("This server has no sign-in");
        };
    }
}
