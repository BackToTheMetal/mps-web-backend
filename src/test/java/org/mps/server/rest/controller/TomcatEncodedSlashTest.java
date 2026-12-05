package org.mps.server.rest.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mps.server.config.SecurityConfiguration;
import org.mps.server.config.SecurityProperties;
import org.mps.server.config.ServerProperties;
import org.mps.server.config.WebConfiguration;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

class TomcatEncodedSlashTest {
    @Test
    void embeddedTomcatAllowsEncodedSlashWithSpringSecurity() throws Exception {
        final String repoId = UUID.randomUUID().toString();
        try (final var ctx = new SpringApplicationBuilder(MinimalTomcatApp.class)
                .run(
                        "--server.port=0",
                        "--mps.server.database-url=jdbc:mysql://localhost/test",
                        "--mps.server.pool-size=1",
                        "--mps.server.pool-timeout-ms=250",
                        "--mps.server.block-bytes=256")) {
            final int port = ((ServletWebServerApplicationContext) ctx).getWebServer().getPort();
            final var client = HttpClient.newHttpClient();
            final var req = HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:" + port + "/api/repositories/" + repoId + "/branches/work%2Ftest/working-copy"))
                    .GET().build();
            final var res = client.send(req, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, res.statusCode(), "Body: " + res.body());
        }
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @org.springframework.boot.autoconfigure.EnableAutoConfiguration(exclude = DataSourceAutoConfiguration.class)
    @org.springframework.boot.context.properties.EnableConfigurationProperties({ServerProperties.class, SecurityProperties.class})
    @Import({WebConfiguration.class, SecurityConfiguration.class})
    @RestController
    static class MinimalTomcatApp {
        @GetMapping("/api/repositories/{repoId}/branches/{branchId}/working-copy")
        public String workingCopy(@PathVariable String repoId, @PathVariable String branchId) {
            return repoId + ":" + branchId;
        }
    }
}
