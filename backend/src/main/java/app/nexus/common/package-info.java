/**
 * Shared kernel: configuration, persistence setup, error model and web infrastructure used by every module.
 * Open module: other modules may use any of its packages. It must never depend on a feature module.
 */
@ApplicationModule(displayName = "Common", type = ApplicationModule.Type.OPEN)
package app.nexus.common;

import org.springframework.modulith.ApplicationModule;
