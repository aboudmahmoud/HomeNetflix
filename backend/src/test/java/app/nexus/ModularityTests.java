package app.nexus;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModularityTests {

    private final ApplicationModules modules = ApplicationModules.of(NexusApplication.class);

    @Test
    void moduleBoundariesAreRespected() {
        modules.verify();
    }
}
