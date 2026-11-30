package app.nexus.dashboard.web;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import app.nexus.common.config.NexusProperties;
import app.nexus.playback.ActivePlayback;
import app.nexus.playback.ActivePlayback.ActiveStream;
import app.nexus.system.ServerIdentityService;
import app.nexus.system.ServerIdentityService.ServerIdentity;

@RestController
@RequestMapping(path = "/api/v1/admin/dashboard", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Dashboard", description = "Server status for the desktop dashboard (server PC only)")
class DashboardController {

    private final ServerIdentityService identity;
    private final ActivePlayback playback;
    private final NexusProperties properties;
    private final Environment environment;

    DashboardController(ServerIdentityService identity, ActivePlayback playback, NexusProperties properties,
                        Environment environment) {
        this.identity = identity;
        this.playback = playback;
        this.properties = properties;
        this.environment = environment;
    }

    record ServerStatus(String serverId, String serverName, String version, Instant startedAt, long uptimeSeconds,
                        int port, List<String> addresses, String dataDir) {
    }

    /** Percentages are 0-100, or null when the OS does not report them. */
    record MachineStatus(Double cpuPercent, Double serverCpuPercent, Long memoryTotalBytes, Long memoryUsedBytes,
                         long serverMemoryUsedBytes, long serverMemoryMaxBytes, int processors) {
    }

    record DiskStatus(String path, long totalBytes, long freeBytes) {
    }

    record DashboardResponse(ServerStatus server, MachineStatus machine, List<DiskStatus> disks,
                             List<ActiveStream> streams, int transcodes) {
    }

    @GetMapping
    @Operation(summary = "Snapshot of server status, resource use and active streams")
    DashboardResponse dashboard() {
        List<ActiveStream> streams = playback.activeStreams();
        int transcodes = (int) streams.stream().filter(ActiveStream::transcoding).count();
        return new DashboardResponse(server(), machine(), disks(), streams, transcodes);
    }

    private ServerStatus server() {
        ServerIdentity id = identity.identity();
        var runtime = ManagementFactory.getRuntimeMXBean();
        int port = environment.getProperty("local.server.port", Integer.class,
                environment.getProperty("server.port", Integer.class, 8420));
        return new ServerStatus(id.serverId(), id.serverName(), id.version(),
                Instant.ofEpochMilli(runtime.getStartTime()), runtime.getUptime() / 1000, port,
                lanAddresses(), properties.resolvedDataDir().toString());
    }

    /** IPv4 addresses of network adapters that are up, excluding loopback and virtual adapters where detectable. */
    static List<String> lanAddresses() {
        List<String> result = new ArrayList<>();
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback() || nic.isVirtual() || isLikelyVirtual(nic.getDisplayName())) {
                    continue;
                }
                for (InetAddress address : Collections.list(nic.getInetAddresses())) {
                    if (address instanceof Inet4Address && !address.isLinkLocalAddress()) {
                        result.add(address.getHostAddress());
                    }
                }
            }
        } catch (SocketException e) {
            // No adapters readable: the dashboard shows none.
        }
        return result;
    }

    private static boolean isLikelyVirtual(String name) {
        if (name == null) {
            return false;
        }
        String n = name.toLowerCase();
        return n.contains("hyper-v") || n.contains("vmware") || n.contains("virtualbox") || n.contains("wsl")
                || n.contains("vethernet") || n.contains("loopback") || n.contains("tap-") || n.contains("wintun");
    }

    private static MachineStatus machine() {
        var os = ManagementFactory.getOperatingSystemMXBean();
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        Double cpu = null;
        Double serverCpu = null;
        Long total = null;
        Long used = null;
        if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
            cpu = percent(sun.getCpuLoad());
            serverCpu = percent(sun.getProcessCpuLoad());
            total = sun.getTotalMemorySize();
            used = total - sun.getFreeMemorySize();
        }
        return new MachineStatus(cpu, serverCpu, total, used, heap.getUsed(), heap.getMax(),
                os.getAvailableProcessors());
    }

    private static Double percent(double load) {
        return load < 0 ? null : Math.round(load * 1000) / 10.0;
    }

    private static List<DiskStatus> disks() {
        List<DiskStatus> result = new ArrayList<>();
        File[] roots = File.listRoots();
        if (roots != null) {
            for (File root : roots) {
                long total = root.getTotalSpace();
                if (total > 0) {
                    result.add(new DiskStatus(root.getPath(), total, root.getUsableSpace()));
                }
            }
        }
        return result;
    }
}
