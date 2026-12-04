package org.mps.server.jbehave;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Maven Failsafe integration entry point running JBehave stories against a provisioned Dolt backend.
 */
class MpsJBehaveIT {

    @Test
    void runJBehaveStorySuiteAboveRestApi() throws Exception {
        final String doltUrl = System.getenv().getOrDefault("MPS_TEST_DOLT_URL", "");
        assumeTrue(!doltUrl.isBlank(), "Set MPS_TEST_DOLT_URL to run JBehave integration tests against Dolt.");

        final Path pluginDir = Path.of(System.getenv().getOrDefault("MPS_TEST_PLUGIN_DIRECTORY",
                System.getProperty("mps.test.plugin.dir", "src/test/resources/plugin/mindmap/target")));
        final Path storiesDir = Path.of(System.getenv().getOrDefault("MPS_TEST_STORIES_DIRECTORY",
                System.getProperty("mps.test.stories.dir", "src/test/resources/stories")));

        final var config = JBehaveCliRunner.parseArgs(new String[] {
                "--plugin-dir", pluginDir.toString(),
                "--stories-dir", storiesDir.toString()
        });
        JBehaveCliRunner.run(config);
    }
}
