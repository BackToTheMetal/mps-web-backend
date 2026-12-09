package org.mps.server.cucumber;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Maven Failsafe integration entry point running Cucumber features against a provisioned Dolt backend.
 */
class MpsCucumberIT {

    @Test
    void runCucumberFeatureSuiteAboveRestApi() throws Exception {
        final String doltUrl = System.getenv().getOrDefault("MPS_TEST_DOLT_URL", "");
        assumeTrue(!doltUrl.isBlank(), "Set MPS_TEST_DOLT_URL to run Cucumber integration tests against Dolt.");

        final Path pluginDir = Path.of(System.getenv().getOrDefault("MPS_TEST_PLUGIN_DIRECTORY",
                System.getProperty("mps.test.plugin.dir", "src/test/resources/plugin/mindmap")));
        final Path featuresDir = Path.of(System.getenv().getOrDefault("MPS_TEST_FEATURES_DIRECTORY",
                System.getProperty("mps.test.features.dir", "src/test/resources/features")));

        final var config = CucumberCliRunner.parseArgs(new String[] {
                "--plugin-dir", pluginDir.toString(),
                "--features-dir", featuresDir.toString()
        });
        CucumberCliRunner.run(config);
    }
}
