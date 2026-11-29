package app.nexus.identity.web;

import java.util.List;

import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import app.nexus.identity.internal.DeviceAdminService;
import app.nexus.identity.internal.UserAdminService;
import app.nexus.identity.web.IdentityDtos.CreateUserRequest;
import app.nexus.identity.web.IdentityDtos.DeviceResponse;
import app.nexus.identity.web.IdentityDtos.UpdateDeviceRequest;
import app.nexus.identity.web.IdentityDtos.UpdateUserRequest;
import app.nexus.identity.web.IdentityDtos.UserResponse;

/** Admin-only (enforced by the security filter chain for {@code /api/v1/admin/**}). */
@RestController
@RequestMapping(path = "/api/v1/admin", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Admin: users and devices")
class AdminIdentityController {

    private final UserAdminService userAdmin;
    private final DeviceAdminService deviceAdmin;

    AdminIdentityController(UserAdminService userAdmin, DeviceAdminService deviceAdmin) {
        this.userAdmin = userAdmin;
        this.deviceAdmin = deviceAdmin;
    }

    @GetMapping("/users")
    @Operation(summary = "List all users")
    List<UserResponse> listUsers() {
        return userAdmin.list().stream().map(UserResponse::of).toList();
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a user profile")
    UserResponse createUser(@Valid @RequestBody CreateUserRequest body) {
        return UserResponse.of(userAdmin.create(new UserAdminService.CreateUser(body.username(), body.password(),
                body.displayName(), body.role(), body.pin(), body.maxContentRating())));
    }

    @PatchMapping("/users/{id}")
    @Operation(summary = "Update a user profile")
    UserResponse updateUser(@PathVariable long id, @Valid @RequestBody UpdateUserRequest body) {
        return UserResponse.of(userAdmin.update(id, new UserAdminService.UpdateUser(body.displayName(), body.role(),
                body.password(), body.pin(), body.maxContentRating(), body.disabled())));
    }

    @DeleteMapping("/users/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a user and their watch history")
    void deleteUser(@PathVariable long id) {
        userAdmin.delete(id);
    }

    @GetMapping("/devices")
    @Operation(summary = "List devices with the profiles signed in on each")
    List<DeviceResponse> listDevices() {
        return deviceAdmin.list().stream().map(DeviceResponse::of).toList();
    }

    @PatchMapping("/devices/{id}")
    @Operation(summary = "Rename, block or unblock a device")
    DeviceResponse updateDevice(@PathVariable long id, @Valid @RequestBody UpdateDeviceRequest body) {
        var device = deviceAdmin.update(id, body.name(), body.blocked());
        return deviceAdmin.list().stream()
                .filter(d -> d.device().getId().equals(device.getId()))
                .findFirst().map(DeviceResponse::of)
                .orElseGet(() -> DeviceResponse.of(device, List.of()));
    }

    @DeleteMapping("/devices/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Forget a device and sign out all its profiles")
    void deleteDevice(@PathVariable long id) {
        deviceAdmin.delete(id);
    }
}
