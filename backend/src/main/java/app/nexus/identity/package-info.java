/**
 * Identity module: users (profiles), devices, access tokens, authentication and authorization.
 * Public API for other modules: {@link app.nexus.identity.NexusPrincipal} (inject with
 * {@code @AuthenticationPrincipal}) and {@link app.nexus.identity.Role}.
 */
@ApplicationModule(displayName = "Identity")
package app.nexus.identity;

import org.springframework.modulith.ApplicationModule;
