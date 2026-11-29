package app.nexus.common.web;

import java.util.List;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI metadata. The server URL is relative on purpose: clients connect to whatever LAN address they discovered,
 * and a fixed document keeps the committed contract ({@code shared/api/openapi.json}) free of host-specific noise.
 */
@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

    @Bean
    OpenAPI nexusOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("NEXUS API")
                        .version("v1")
                        .description("Personal media server API. See docs/03-api-contracts.md."))
                .servers(List.of(new Server().url("/")));
    }
}
