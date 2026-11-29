/**
 * Identity module: who is watching. There are no accounts or sign-in: everyone who can reach the server watches as
 * the one household profile created by the schema. Watch progress is still stored per profile, so separate
 * profiles can be added later without changing the other modules.
 *
 * <p>Public API for other modules: {@link app.nexus.identity.Viewer}, which any controller method can take as a
 * parameter.
 */
@ApplicationModule(displayName = "Identity")
package app.nexus.identity;

import org.springframework.modulith.ApplicationModule;
