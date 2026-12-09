package org.mps.server.cucumber;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Unit tests for {@link CucumberCliRunner} argument parsing and feature discovery.
 */
class CucumberRunnerTest {

    @Test
    void parsesFlagsAndPositionalArgumentsForPluginAndFeaturesDirectories(@TempDir Path temp) throws IOException {
        final Path plugins = Files.createDirectories(temp.resolve("plugin"));
        final Path features = Files.createDirectories(temp.resolve("features"));
        Files.writeString(features.resolve("example.feature"), "Feature: Example\n  Scenario: Empty\n");

        final var flagged = CucumberCliRunner.parseArgs(new String[] {
                "--plugin-dir", plugins.toString(),
                "--features-dir", features.toString(),
                "--dolt-url", "jdbc:mysql://127.0.0.1:3307/"
        });
        assertEquals(plugins, flagged.pluginDirectory());
        assertEquals(features, flagged.featuresDirectory());

        final var positional = CucumberCliRunner.parseArgs(new String[] { plugins.toString(), features.toString() });
        assertEquals(plugins, positional.pluginDirectory());
        assertEquals(features, positional.featuresDirectory());

        final List<String> discovered = CucumberCliRunner.discoverFeaturePaths(features, null);
        assertEquals(List.of("example.feature"), discovered);

        assertThrows(IllegalArgumentException.class, () -> CucumberCliRunner.parseArgs(new String[] { plugins.toString() }));
    }

    @Test
    void discoversAndBindsAllBundledFeatures(@TempDir Path reports) throws IOException {
        final Path featuresDir = Path.of("src/test/resources/features");
        final List<String> featurePaths = CucumberCliRunner.discoverFeaturePaths(featuresDir, null);
        assertEquals(8, featurePaths.size());
        assertTrue(featurePaths.contains("tutorial/07_language_upgrade_and_migration.feature"));
        final int scenarios = CucumberCliRunner.runFeatures(featuresDir, featurePaths, reports,
                () -> new ScenarioContext("http://127.0.0.1:1", "unused-repo", "unused-head"), true);
        assertTrue(scenarios >= featurePaths.size());
    }

    @Test
    void resolvesVersionedMindmapPluginsForV1AndV2(@TempDir Path temp) throws IOException {
        final Path mindmapRoot = Path.of("src/test/resources/plugin/mindmap");
        final var v1 = DoltTestHarness.resolvePluginBundle(mindmapRoot, "v1", temp.resolve("v1"));
        assertEquals("v1", v1.version());
        assertTrue(Files.isRegularFile(v1.mindmapHome().resolve(".mps/modules.xml")));
        assertTrue(v1.mindmapHome().toString().replace('\\', '/').contains("/v1/"));

        final var v2 = DoltTestHarness.resolvePluginBundle(mindmapRoot, "v2", temp.resolve("v2"));
        assertEquals("v2", v2.version());
        assertTrue(Files.isRegularFile(v2.mindmapHome().resolve(".mps/modules.xml")));
        assertTrue(v2.mindmapHome().toString().replace('\\', '/').contains("/v2/"));

        final var defaultBundle = DoltTestHarness.resolvePluginBundle(Path.of("src/test/resources/plugin"), null, temp.resolve("default"));
        assertEquals("v2", defaultBundle.version());
    }

    @Test
    void testJwtIssuerProducesValidJwksAndSpringDecodableRs256Jwt() throws Exception {
        try (final var issuer = new TestJwtIssuer()) {
            final String token = issuer.mintToken("alice", List.of("mps-admins", "devs"));
            final var decoder = NimbusJwtDecoder.withJwkSetUri(issuer.jwksUri()).build();
            final var jwt = decoder.decode(token);
            assertEquals("alice", jwt.getSubject());
            assertEquals(List.of("mps-admins", "devs"), jwt.getClaimAsStringList("groups"));
        }
    }
}
