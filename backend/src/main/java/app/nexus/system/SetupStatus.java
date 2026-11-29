package app.nexus.system;

/**
 * Implemented by the identity module so {@code /system/info} can report whether first-run setup is pending
 * without the system module depending on identity.
 */
public interface SetupStatus {

    boolean setupRequired();
}
