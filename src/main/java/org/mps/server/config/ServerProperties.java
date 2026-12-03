package org.mps.server.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("mps.server")
public record ServerProperties(
        @NotBlank String databaseUrl,
        String databaseUser,
        String databasePassword,
        @Pattern(regexp = "[A-Za-z][A-Za-z0-9_]{0,47}") String doltDatabase,
        @Min(1) int poolSize,
        @Min(250) long poolTimeoutMs,
        @Min(256) int blockBytes,
        String agreementHome,
        String pluginDirectory,
        String editorOrigin,
        String editorWebHome,
        String experimentFile,
        String experimentId) {
}
