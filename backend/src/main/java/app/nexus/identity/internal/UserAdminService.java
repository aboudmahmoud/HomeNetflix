package app.nexus.identity.internal;

import java.time.Clock;
import java.util.List;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.identity.Role;

/** Administrator management of user profiles. Guarantees at least one enabled administrator always exists. */
@Service
public class UserAdminService {

    private final UserRepository users;
    private final TokenService tokenService;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    UserAdminService(UserRepository users, TokenService tokenService, PasswordEncoder passwordEncoder, Clock clock) {
        this.users = users;
        this.tokenService = tokenService;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    public record CreateUser(String username, String password, String displayName, Role role, String pin,
                             String maxContentRating) {
    }

    /**
     * Partial update; {@code null} fields are left unchanged. {@code pin = ""} removes the PIN and
     * {@code maxContentRating = ""} removes the restriction.
     */
    public record UpdateUser(String displayName, Role role, String password, String pin, String maxContentRating,
                             Boolean disabled) {
    }

    @Transactional(readOnly = true)
    public List<User> list() {
        return users.findAllByOrderByDisplayNameAsc();
    }

    @Transactional
    public User create(CreateUser command) {
        if (users.existsByUsername(command.username())) {
            throw new ApiException(ErrorCode.USERNAME_TAKEN, "That username is already in use.");
        }
        User user = new User(command.username(), command.displayName(), passwordEncoder.encode(command.password()),
                command.role(), clock.instant());
        if (command.pin() != null && !command.pin().isEmpty()) {
            user.setPinHash(passwordEncoder.encode(command.pin()));
        }
        user.setMaxContentRating(blankToNull(command.maxContentRating()));
        return users.save(user);
    }

    @Transactional
    public User update(long userId, UpdateUser command) {
        User user = find(userId);
        boolean losesAdmin = user.getRole() == Role.ADMIN && !user.isDisabled()
                && (command.role() == Role.USER || Boolean.TRUE.equals(command.disabled()));
        if (losesAdmin) {
            requireAnotherEnabledAdmin();
        }
        if (command.displayName() != null) {
            user.setDisplayName(command.displayName());
        }
        if (command.role() != null) {
            user.setRole(command.role());
        }
        if (command.pin() != null) {
            user.setPinHash(command.pin().isEmpty() ? null : passwordEncoder.encode(command.pin()));
        }
        if (command.maxContentRating() != null) {
            user.setMaxContentRating(blankToNull(command.maxContentRating()));
        }
        if (command.password() != null) {
            user.setPasswordHash(passwordEncoder.encode(command.password()));
            tokenService.revokeAllForUser(userId);
        }
        if (command.disabled() != null) {
            user.setDisabled(command.disabled());
            if (command.disabled()) {
                tokenService.revokeAllForUser(userId);
            }
        }
        return user;
    }

    @Transactional
    public void delete(long userId) {
        User user = find(userId);
        if (user.getRole() == Role.ADMIN && !user.isDisabled()) {
            requireAnotherEnabledAdmin();
        }
        users.delete(user); // tokens, progress and history cascade in the database
    }

    private User find(long userId) {
        return users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "User not found."));
    }

    private void requireAnotherEnabledAdmin() {
        if (users.countByRoleAndDisabledFalse(Role.ADMIN) <= 1) {
            throw new ApiException(ErrorCode.LAST_ADMIN, "At least one enabled administrator must remain.");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
