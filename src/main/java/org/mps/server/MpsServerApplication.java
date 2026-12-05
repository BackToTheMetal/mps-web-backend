package org.mps.server;

import java.util.Arrays;

import org.mps.server.config.SecurityProperties;
import org.mps.server.config.ServerProperties;
import org.mps.server.model.JsonCodec;
import org.mps.server.service.RepositoryService;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@SpringBootApplication
@EnableConfigurationProperties({ServerProperties.class, SecurityProperties.class})
public class MpsServerApplication {
    public static void main(String[] args) {
        final var application = new SpringApplication(MpsServerApplication.class);
        final boolean provision = Arrays.stream(args).anyMatch(arg -> "--provision".equals(arg) || arg.startsWith("--provision="));
        if (provision) {
            application.setWebApplicationType(WebApplicationType.NONE);
            try (final var context = application.run(args)) {
                // Provisioning runs before the non-web context closes.
            }
        } else {
            application.run(args);
        }
    }

    @Bean
    ApplicationRunner provision(RepositoryService repositories, Environment settings) {
        return arguments -> {
            if (!arguments.containsOption("provision")) {
                return;
            }
            final boolean samples = arguments.containsOption("samples");
            final String provider = settings.getProperty("language");
            final var result = repositories.provision(settings.getProperty("repository", "Default Repository"), settings.getProperty("model", "example.main"), provider, samples);
            System.out.println(JsonCodec.write(result));
        };
    }
}
