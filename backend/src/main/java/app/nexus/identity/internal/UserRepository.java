package app.nexus.identity.internal;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import app.nexus.identity.Role;

public interface UserRepository extends JpaRepository<User, Long> {

    /** {@code users.username} is {@code COLLATE NOCASE}, so this lookup is case-insensitive. */
    Optional<User> findByUsername(String username);

    boolean existsByUsername(String username);

    long countByRoleAndDisabledFalse(Role role);

    List<User> findAllByOrderByDisplayNameAsc();

    List<User> findAllByDisabledFalseOrderByDisplayNameAsc();
}
