package app.nexus.identity.internal;

import java.time.Clock;
import java.util.List;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.common.web.ClientAddress;
import app.nexus.identity.NexusPrincipal;
import app.nexus.identity.Role;
import app.nexus.identity.internal.TokenService.IssuedToken;
import app.nexus.system.ServerIdentityService;
import app.nexus.system.SetupStatus;

/** First-run setup, sign-in, profile switching and sign-out. */
@Service
public class AuthService implements SetupStatus {

    private static final String INVALID_CREDENTIALS = "Invalid username or password.";

    private final UserRepository users;
    private final DeviceRepository devices;
    private final TokenService tokenService;
    private final PasswordEncoder passwordEncoder;
    private final LoginThrottle throttle;
    private final ServerIdentityService serverIdentity;
    private final Clock clock;
    /** Hash of a random value, verified against when the username does not exist, so timing doesn't reveal accounts. */
    private final String dummyHash;
    private volatile boolean setupDone;

    AuthService(UserRepository users, DeviceRepository devices, TokenService tokenService,
                PasswordEncoder passwordEncoder, LoginThrottle throttle, ServerIdentityService serverIdentity,
                Clock clock) {
        this.users = users;
        this.devices = devices;
        this.tokenService = tokenService;
        this.passwordEncoder = passwordEncoder;
        this.throttle = throttle;
        this.serverIdentity = serverIdentity;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("nexus-timing-equalizer");
    }

    public record SessionResult(User user, Device device, IssuedToken token) {
    }

    public record SetupCommand(String username, String password, String displayName, String serverName,
                               DeviceInfo device) {
    }

    @Override
    public boolean setupRequired() {
        if (setupDone) {
            return false;
        }
        boolean required = users.count() == 0;
        if (!required) {
            setupDone = true;
        }
        return required;
    }

    /**
     * Creates the first administrator. Only allowed from the host itself, so nobody else on the LAN can claim the
     * server before its owner does; synchronized so two concurrent requests cannot both succeed.
     */
    @Transactional
    public synchronized SessionResult setup(SetupCommand command, String remoteIp) {
        if (!ClientAddress.isLoopback(remoteIp)) {
            throw new ApiException(ErrorCode.SETUP_LOCALHOST_ONLY, "Initial setup must be performed on the server PC.");
        }
        if (users.count() > 0) {
            throw new ApiException(ErrorCode.SETUP_ALREADY_COMPLETED, "Setup has already been completed.");
        }
        User admin = users.save(new User(command.username(), command.displayName(),
                passwordEncoder.encode(command.password()), Role.ADMIN, clock.instant()));
        admin.setLastLoginAt(clock.instant());
        if (command.serverName() != null && !command.serverName().isBlank()) {
            serverIdentity.rename(command.serverName().strip());
        }
        Device device = registerDevice(command.device(), remoteIp);
        setupDone = true;
        return new SessionResult(admin, device, tokenService.issue(admin, device));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public SessionResult login(String username, String password, DeviceInfo deviceInfo, String remoteIp) {
        String key = LoginThrottle.accountKey(username);
        throttle.check(key, remoteIp);

        User user = users.findByUsername(username).orElse(null);
        boolean valid = passwordEncoder.matches(password, user != null ? user.getPasswordHash() : dummyHash);
        if (user == null || !valid || user.isDisabled()) {
            throttle.recordFailure(key, remoteIp);
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, INVALID_CREDENTIALS);
        }
        throttle.recordSuccess(key);

        Device device = registerDevice(deviceInfo, remoteIp);
        user.setLastLoginAt(clock.instant());
        return new SessionResult(user, device, tokenService.issue(user, device));
    }

    /**
     * "Who's watching?" on a device that already has a signed-in profile. The target profile's PIN is required if
     * it has one. Admin profiles without a PIN cannot be switched to (that would hand admin rights to anyone holding
     * the device); they sign in with their password instead. The previous profile's token is revoked.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public SessionResult switchProfile(NexusPrincipal current, long targetUserId, String pin, String remoteIp) {
        User target = users.findById(targetUserId)
                .filter(u -> !u.isDisabled())
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Profile not found."));
        Device device = devices.findById(current.deviceId())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "Device no longer registered."));

        if (target.hasPin()) {
            String key = LoginThrottle.pinKey(target.getId());
            throttle.check(key, remoteIp);
            if (pin == null || !passwordEncoder.matches(pin, target.getPinHash())) {
                throttle.recordFailure(key, remoteIp);
                throw new ApiException(ErrorCode.INVALID_PIN, "Incorrect PIN.");
            }
            throttle.recordSuccess(key);
        } else if (target.getRole() == Role.ADMIN && target.getId() != current.userId()) {
            throw new ApiException(ErrorCode.PROFILE_SWITCH_NOT_ALLOWED,
                    "This profile has no PIN. Sign in with its password instead.");
        }

        tokenService.revoke(current.tokenId());
        target.setLastLoginAt(clock.instant());
        return new SessionResult(target, device, tokenService.issue(target, device));
    }

    @Transactional
    public void logout(NexusPrincipal principal) {
        tokenService.revoke(principal.tokenId());
    }

    @Transactional(noRollbackFor = ApiException.class)
    public void changeOwnPassword(NexusPrincipal principal, String currentPassword, String newPassword,
                                  String remoteIp) {
        User user = users.findById(principal.userId()).orElseThrow();
        String key = LoginThrottle.accountKey(user.getUsername());
        throttle.check(key, remoteIp);
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throttle.recordFailure(key, remoteIp);
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, "Current password is incorrect.");
        }
        throttle.recordSuccess(key);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        tokenService.revokeAllForUserExcept(user.getId(), principal.tokenId());
    }

    @Transactional(readOnly = true)
    public List<User> profiles() {
        return users.findAllByDisabledFalseOrderByDisplayNameAsc();
    }

    @Transactional(readOnly = true)
    public SessionView current(NexusPrincipal principal) {
        return new SessionView(users.findById(principal.userId()).orElseThrow(),
                devices.findById(principal.deviceId()).orElseThrow());
    }

    public record SessionView(User user, Device device) {
    }

    private Device registerDevice(DeviceInfo info, String remoteIp) {
        Device device = devices.findByDeviceUuid(info.uuid())
                .orElseGet(() -> new Device(info.uuid(), info.name(), info.platform(), clock.instant()));
        if (device.isBlocked()) {
            throw new ApiException(ErrorCode.DEVICE_BLOCKED, "This device has been blocked by the administrator.");
        }
        device.setName(info.name());
        device.setPlatform(info.platform());
        device.setAppVersion(info.appVersion());
        device.seen(remoteIp, clock.instant());
        return devices.save(device);
    }
}
