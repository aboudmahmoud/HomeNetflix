/**
 * Dashboard module: a read-only snapshot of the server for the desktop app's dashboard (addresses to connect from,
 * uptime, CPU/memory/disk use, active streams). Served under {@code /api/v1/admin}, so only the server PC can read it.
 */
@ApplicationModule(displayName = "Dashboard")
package app.nexus.dashboard;

import org.springframework.modulith.ApplicationModule;
