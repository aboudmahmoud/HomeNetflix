package app.nexus.identity.internal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccessTokenRepository extends JpaRepository<AccessToken, Long> {

    @Query("select t from AccessToken t join fetch t.user join fetch t.device where t.tokenHash = :hash")
    Optional<AccessToken> findByHashWithUserAndDevice(@Param("hash") String hash);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update AccessToken t set t.revokedAt = :now where t.user.id = :userId and t.revokedAt is null")
    int revokeAllForUser(@Param("userId") long userId, @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update AccessToken t set t.revokedAt = :now
            where t.user.id = :userId and t.id <> :keepTokenId and t.revokedAt is null""")
    int revokeAllForUserExcept(@Param("userId") long userId, @Param("keepTokenId") long keepTokenId,
                               @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update AccessToken t set t.revokedAt = :now where t.device.id = :deviceId and t.revokedAt is null")
    int revokeAllForDevice(@Param("deviceId") long deviceId, @Param("now") Instant now);

    /** (deviceId, username) pairs for every token that is not revoked and not expired. */
    @Query("""
            select distinct t.device.id, t.user.username from AccessToken t
            where t.revokedAt is null and (t.expiresAt is null or t.expiresAt > :now)""")
    List<Object[]> findActiveDeviceUsers(@Param("now") Instant now);
}
