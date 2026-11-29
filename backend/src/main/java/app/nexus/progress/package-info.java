/**
 * Progress module: per-profile resume positions, watched state, play counts and watch history. Written by the
 * playback module during playback and by users marking titles watched; read by the catalog (continue watching,
 * next up, progress bars). Public API: {@link app.nexus.progress.ProgressService}.
 */
@ApplicationModule(displayName = "Progress")
package app.nexus.progress;

import org.springframework.modulith.ApplicationModule;
