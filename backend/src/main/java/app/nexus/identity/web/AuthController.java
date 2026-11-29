package app.nexus.identity.web;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import app.nexus.common.web.ClientAddress;
import app.nexus.identity.NexusPrincipal;
import app.nexus.identity.internal.AuthService;
import app.nexus.identity.internal.AuthService.SessionView;
import app.nexus.identity.web.IdentityDtos.ChangePasswordRequest;
import app.nexus.identity.web.IdentityDtos.DeviceResponse;
import app.nexus.identity.web.IdentityDtos.LoginRequest;
import app.nexus.identity.web.IdentityDtos.MeResponse;
import app.nexus.identity.web.IdentityDtos.ProfileResponse;
import app.nexus.identity.web.IdentityDtos.SessionResponse;
import app.nexus.identity.web.IdentityDtos.SetupRequest;
import app.nexus.identity.web.IdentityDtos.SwitchProfileRequest;
import app.nexus.identity.web.IdentityDtos.UserResponse;

@RestController
@Tag(name = "Authentication", description = "First-run setup, sign-in, profiles and the current session")
class AuthController {

    private final AuthService authService;

    AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping(path = "/api/v1/system/setup", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Create the first administrator (only while no users exist, only from the server PC)")
    ResponseEntity<SessionResponse> setup(@Valid @RequestBody SetupRequest body, HttpServletRequest request) {
        var result = authService.setup(new AuthService.SetupCommand(body.username(), body.password(),
                body.displayName(), body.serverName(), body.device()), ClientAddress.of(request));
        return SessionResponses.of(result, HttpStatus.CREATED, request);
    }

    @PostMapping(path = "/api/v1/auth/login", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Sign in with username and password; registers or updates the device")
    ResponseEntity<SessionResponse> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        var result = authService.login(body.username(), body.password(), body.device(), ClientAddress.of(request));
        return SessionResponses.of(result, HttpStatus.OK, request);
    }

    @GetMapping(path = "/api/v1/auth/profiles", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Profiles for the \"Who's watching?\" picker on a signed-in device")
    List<ProfileResponse> profiles() {
        return authService.profiles().stream().map(ProfileResponse::of).toList();
    }

    @PostMapping(path = "/api/v1/auth/switch-profile", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Switch this device to another profile (PIN required if the profile has one)")
    ResponseEntity<SessionResponse> switchProfile(@AuthenticationPrincipal NexusPrincipal principal,
                                                  @Valid @RequestBody SwitchProfileRequest body,
                                                  HttpServletRequest request) {
        var result = authService.switchProfile(principal, body.userId(), body.pin(), ClientAddress.of(request));
        return SessionResponses.of(result, HttpStatus.OK, request);
    }

    @PostMapping("/api/v1/auth/logout")
    @Operation(summary = "Revoke the current token")
    ResponseEntity<Void> logout(@AuthenticationPrincipal NexusPrincipal principal, HttpServletRequest request) {
        authService.logout(principal);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, SessionResponses.clearedCookie(request).toString())
                .build();
    }

    @GetMapping(path = "/api/v1/me", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "The signed-in profile and device")
    MeResponse me(@AuthenticationPrincipal NexusPrincipal principal) {
        SessionView view = authService.current(principal);
        return new MeResponse(UserResponse.of(view.user()),
                DeviceResponse.of(view.device(), List.of(view.user().getUsername())));
    }

    @PostMapping("/api/v1/me/password")
    @Operation(summary = "Change own password; signs out all other devices")
    ResponseEntity<Void> changePassword(@AuthenticationPrincipal NexusPrincipal principal,
                                        @Valid @RequestBody ChangePasswordRequest body, HttpServletRequest request) {
        authService.changeOwnPassword(principal, body.currentPassword(), body.newPassword(), ClientAddress.of(request));
        return ResponseEntity.noContent().build();
    }
}
