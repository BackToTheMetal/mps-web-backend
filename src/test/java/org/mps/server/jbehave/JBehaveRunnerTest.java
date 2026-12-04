package org.mps.server.jbehave;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Unit tests for {@link JBehaveCliRunner} argument parsing and story discovery.
 */
class JBehaveRunnerTest {

    @Test
    void parsesFlagsAndPositionalArgumentsForPluginAndStoriesDirectories(@TempDir Path temp) throws IOException {
        final Path plugins = Files.createDirectories(temp.resolve("plugin"));
        final Path stories = Files.createDirectories(temp.resolve("stories"));
        Files.writeString(stories.resolve("example.story"), "Scenario: Empty\n");

        final var flagged = JBehaveCliRunner.parseArgs(new String[] {
                "--plugin-dir", plugins.toString(),
                "--stories-dir", stories.toString(),
                "--dolt-url", "jdbc:mysql://127.0.0.1:3307/"
        });
        assertEquals(plugins, flagged.pluginDirectory());
        assertEquals(stories, flagged.storiesDirectory());

        final var positional = JBehaveCliRunner.parseArgs(new String[] { plugins.toString(), stories.toString() });
        assertEquals(plugins, positional.pluginDirectory());
        assertEquals(stories, positional.storiesDirectory());

        final List<String> discovered = JBehaveCliRunner.discoverStoryPaths(stories, null);
        assertEquals(List.of("example.story"), discovered);

        assertThrows(IllegalArgumentException.class, () -> JBehaveCliRunner.parseArgs(new String[] { plugins.toString() }));
    }

    @Test
    void discoversAllBundledStories() throws IOException {
        final Path storiesDir = Path.of("src/test/resources/stories");
        final List<String> storyPaths = JBehaveCliRunner.discoverStoryPaths(storiesDir, null);
        assertEquals(6, storyPaths.size());
    }
}
