package app.nexus.identity;

/**
 * The profile a request watches as. Declare it as a controller method parameter to receive it
 * (resolved by {@code ViewerConfig}).
 */
public record Viewer(long userId) {

    /** The household profile inserted by the schema migration ({@code users.id = 1}). */
    public static final Viewer HOUSEHOLD = new Viewer(1);
}
