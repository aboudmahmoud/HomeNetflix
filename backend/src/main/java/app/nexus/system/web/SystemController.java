package app.nexus.system.web;

import javax.sql.DataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import app.nexus.system.ServerIdentityService;
import app.nexus.system.SetupStatus;
import app.nexus.system.ServerIdentityService.ServerIdentity;

@RestController
@RequestMapping(path = "/api/v1/system", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "System", description = "Server identity and health")
class SystemController {

    private static final Logger log = LoggerFactory.getLogger(SystemController.class);

    private final ServerIdentityService identityService;
    private final SetupStatus setupStatus;
    private final DataSource dataSource;

    SystemController(ServerIdentityService identityService, SetupStatus setupStatus, DataSource dataSource) {
        this.identityService = identityService;
        this.setupStatus = setupStatus;
        this.dataSource = dataSource;
    }

    @GetMapping("/info")
    @Operation(summary = "Public server identity, used by discovery and the connect screen")
    SystemInfoResponse info() {
        ServerIdentity identity = identityService.identity();
        return new SystemInfoResponse(identity.serverId(), identity.serverName(), identity.version(),
                setupStatus.setupRequired());
    }

    @GetMapping("/health")
    @Operation(summary = "Liveness and database health, polled by the Windows service host")
    ResponseEntity<HealthResponse> health() {
        boolean databaseUp = isDatabaseUp();
        HealthResponse body = new HealthResponse(databaseUp ? "UP" : "DOWN", databaseUp ? "UP" : "DOWN");
        return ResponseEntity.status(databaseUp ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }

    private boolean isDatabaseUp() {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("SELECT 1");
            return true;
        } catch (SQLException e) {
            log.warn("Database health check failed", e);
            return false;
        }
    }

    record SystemInfoResponse(String serverId, String serverName, String version, boolean setupRequired) {
    }

    record HealthResponse(String status, String database) {
    }
}
