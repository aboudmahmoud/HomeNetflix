package app.nexus.identity;

/**
 * The authenticated caller: which profile, on which device, through which token.
 * Rebuilt from the database on every request, so role changes and blocks take effect immediately.
 */
public record NexusPrincipal(
        long userId,
        String username,
        String displayName,
        Role role,
        String maxContentRating,
        long deviceId,
        long tokenId,
        CredentialSource source) {

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }

    public enum CredentialSource {
        /** {@code Authorization: Bearer} header (native clients). */
        BEARER,
        /** HttpOnly session cookie (web app). */
        COOKIE
    }
}
