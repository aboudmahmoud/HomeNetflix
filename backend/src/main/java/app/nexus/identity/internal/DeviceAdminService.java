package app.nexus.identity.internal;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;

@Service
public class DeviceAdminService {

    private final DeviceRepository devices;
    private final AccessTokenRepository tokens;
    private final TokenService tokenService;
    private final Clock clock;

    DeviceAdminService(DeviceRepository devices, AccessTokenRepository tokens, TokenService tokenService, Clock clock) {
        this.devices = devices;
        this.tokens = tokens;
        this.tokenService = tokenService;
        this.clock = clock;
    }

    /** A device plus the usernames currently signed in on it. */
    public record DeviceWithUsers(Device device, List<String> signedInUsers) {
    }

    @Transactional(readOnly = true)
    public List<DeviceWithUsers> list() {
        Map<Long, TreeSet<String>> usersByDevice = new HashMap<>();
        for (Object[] row : tokens.findActiveDeviceUsers(clock.instant())) {
            usersByDevice.computeIfAbsent((Long) row[0], id -> new TreeSet<>()).add((String) row[1]);
        }
        List<DeviceWithUsers> result = new ArrayList<>();
        for (Device device : devices.findAllByOrderByLastSeenAtDesc()) {
            result.add(new DeviceWithUsers(device, List.copyOf(usersByDevice.getOrDefault(device.getId(), new TreeSet<>()))));
        }
        return result;
    }

    @Transactional
    public Device update(long deviceId, String name, Boolean blocked) {
        Device device = find(deviceId);
        if (name != null) {
            device.setName(name);
        }
        if (blocked != null) {
            device.setBlocked(blocked);
            if (blocked) {
                tokenService.revokeAllForDevice(deviceId);
            }
        }
        return device;
    }

    @Transactional
    public void delete(long deviceId) {
        devices.delete(find(deviceId)); // tokens cascade in the database
    }

    private Device find(long deviceId) {
        return devices.findById(deviceId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Device not found."));
    }
}
