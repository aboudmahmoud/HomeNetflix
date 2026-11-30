package app.nexus.system.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Graceful stop, used by the Windows service host (Windows has no SIGTERM for a child JVM) and the desktop dashboard.
 * Under {@code /api/v1/admin}, so only the server PC can call it.
 */
@RestController
@RequestMapping("/api/v1/admin/system")
@Tag(name = "System")
class AdminSystemController {

    private static final Logger log = LoggerFactory.getLogger(AdminSystemController.class);

    /** Exit code that tells the Windows service host not to start the server again. */
    static final int RESTART_NOT_WANTED = 3;

    private final ConfigurableApplicationContext context;

    AdminSystemController(ConfigurableApplicationContext context) {
        this.context = context;
    }

    @PostMapping("/shutdown")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Stop the server gracefully (finishes requests, stops conversions, closes the database). "
            + "restart=true exits with code 0 so the service host starts it again; restart=false exits with code "
            + RESTART_NOT_WANTED + ", which tells the service host to stop as well.")
    void shutdown(@RequestParam(defaultValue = "true") boolean restart) {
        int exitCode = restart ? 0 : RESTART_NOT_WANTED;
        log.info("Shutdown requested from the server PC (restart: {})", restart);
        // Not a daemon (request threads are, and new threads inherit it): otherwise the JVM ends with code 0 as soon
        // as the context has closed, before System.exit can set the exit code the service host reads.
        Thread.ofPlatform().name("nexus-shutdown").daemon(false).start(() -> {
            try {
                Thread.sleep(300); // let the 202 reach the caller
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            System.exit(SpringApplication.exit(context, () -> exitCode));
        });
    }
}
