package app.nexus.identity.web;

import java.time.Instant;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.media.Schema;

import app.nexus.identity.Role;
import app.nexus.identity.internal.Device;
import app.nexus.identity.internal.DeviceAdminService.DeviceWithUsers;
import app.nexus.identity.internal.DeviceInfo;
import app.nexus.identity.internal.Platform;
import app.nexus.identity.internal.User;

/** Request and response bodies of the identity API. Entities are never serialized directly. */
final class IdentityDtos {

    private IdentityDtos() {
    }

    static final String USERNAME = "[A-Za-z0-9._-]{3,32}";
    static final String PIN = "\\d{4,6}";
    static final String PIN_OR_EMPTY = "(\\d{4,6})?";

    // ---------------------------------------------------------------- requests

    record SetupRequest(
            @NotBlank @Pattern(regexp = USERNAME) String username,
            @NotBlank @Size(min = 8, max = 256) String password,
            @NotBlank @Size(max = 64) String displayName,
            @Size(max = 64) String serverName,
            @NotNull @Valid DeviceInfo device) {
    }

    record LoginRequest(
            @NotBlank @Size(max = 64) String username,
            @NotBlank @Size(max = 256) String password,
            @NotNull @Valid DeviceInfo device) {
    }

    record SwitchProfileRequest(
            @NotNull Long userId,
            @Pattern(regexp = PIN) String pin) {
    }

    record ChangePasswordRequest(
            @NotBlank @Size(max = 256) String currentPassword,
            @NotBlank @Size(min = 8, max = 256) String newPassword) {
    }

    record CreateUserRequest(
            @NotBlank @Pattern(regexp = USERNAME) String username,
            @NotBlank @Size(min = 8, max = 256) String password,
            @NotBlank @Size(max = 64) String displayName,
            @NotNull Role role,
            @Pattern(regexp = PIN) String pin,
            @Size(max = 16) String maxContentRating) {
    }

    @Schema(description = "Partial update. Omitted fields are unchanged. pin=\"\" removes the PIN; "
            + "maxContentRating=\"\" removes the restriction. Changing the password or disabling signs the user out everywhere.")
    record UpdateUserRequest(
            @Size(min = 1, max = 64) String displayName,
            Role role,
            @Size(min = 8, max = 256) String password,
            @Pattern(regexp = PIN_OR_EMPTY) String pin,
            @Size(max = 16) String maxContentRating,
            Boolean disabled) {
    }

    @Schema(description = "Partial update. Blocking a device signs out every profile on it.")
    record UpdateDeviceRequest(
            @Size(min = 1, max = 64) String name,
            Boolean blocked) {
    }

    // ---------------------------------------------------------------- responses

    record UserResponse(long id, String username, String displayName, Role role, boolean hasPin,
                        String maxContentRating, boolean disabled, Instant createdAt, Instant lastLoginAt) {
        static UserResponse of(User u) {
            return new UserResponse(u.getId(), u.getUsername(), u.getDisplayName(), u.getRole(), u.hasPin(),
                    u.getMaxContentRating(), u.isDisabled(), u.getCreatedAt(), u.getLastLoginAt());
        }
    }

    record DeviceResponse(long id, String name, Platform platform, String appVersion, String lastIp,
                          Instant lastSeenAt, boolean blocked, Instant createdAt, List<String> signedInUsers) {
        static DeviceResponse of(Device d, List<String> signedInUsers) {
            return new DeviceResponse(d.getId(), d.getName(), d.getPlatform(), d.getAppVersion(), d.getLastIp(),
                    d.getLastSeenAt(), d.isBlocked(), d.getCreatedAt(), signedInUsers);
        }

        static DeviceResponse of(DeviceWithUsers d) {
            return of(d.device(), d.signedInUsers());
        }
    }

    @Schema(description = "accessToken is null for WEB devices: the web app receives it only as an HttpOnly cookie.")
    record SessionResponse(String accessToken, String tokenType, UserResponse user, DeviceResponse device) {
    }

    record MeResponse(UserResponse user, DeviceResponse device) {
    }

    @Schema(description = "Entry for the \"Who's watching?\" picker. requiresPassword: admin profile without a PIN, "
            + "which cannot be quick-switched to.")
    record ProfileResponse(long id, String displayName, boolean hasPin, boolean requiresPassword) {
        static ProfileResponse of(User u) {
            return new ProfileResponse(u.getId(), u.getDisplayName(), u.hasPin(),
                    u.getRole() == Role.ADMIN && !u.hasPin());
        }
    }
}
