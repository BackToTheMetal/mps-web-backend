package org.mps.server.karate;

import com.intuit.karate.Results;
import com.intuit.karate.Runner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class MpsIntegrationIT {

    @Test
    void runKarateFeatureSuiteAboveRestApi() throws Exception {
        final Path runDir = Files.createDirectories(Path.of("target/integration-runs", "karate-" + UUID.randomUUID()).toAbsolutePath());
        try (final var harness = new DoltTestHarness(runDir)) {
            harness.migrateAndProvision();
            harness.start();

            System.setProperty("mps.server.baseUrl", harness.baseUrl());
            System.setProperty("mps.server.repoId", harness.repoId());
            System.setProperty("mps.server.mainHead", harness.mainHead());

            final Results results = Runner.path("classpath:features").outputCucumberJson(true).parallel(1);
            Assertions.assertEquals(0, results.getFailCount(), results.getErrorMessages());
        }
    }
}
