package org.mps.server.jbehave;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.jbehave.core.configuration.Configuration;
import org.jbehave.core.configuration.MostUsefulConfiguration;
import org.jbehave.core.embedder.Embedder;
import org.jbehave.core.io.StoryLoader;
import org.jbehave.core.reporters.Format;
import org.jbehave.core.reporters.StoryReporterBuilder;
import org.jbehave.core.steps.InjectableStepsFactory;
import org.jbehave.core.steps.InstanceStepsFactory;
import org.mps.server.jbehave.steps.AssertionSteps;
import org.mps.server.jbehave.steps.BenchmarkSteps;
import org.mps.server.jbehave.steps.HttpContractSteps;
import org.mps.server.jbehave.steps.ModelAndEditSteps;
import org.mps.server.jbehave.steps.PublicationAndMergeSteps;
import org.mps.server.jbehave.steps.SecuritySteps;
import org.mps.server.jbehave.steps.ServerAndBranchSteps;

/**
 * Command-line and programmatic JBehave story runner taking a language plugin folder and a JBehave stories folder.
 */
public final class JBehaveCliRunner {
    public record Config(
            Path pluginDirectory,
            Path storiesDirectory,
            String storyFilter,
            String baseUrl,
            String repoId,
            String mainHead,
            String doltUrl,
            String doltUser,
            String doltPassword,
            Path mpsHome,
            Path serverJar,
            Path databaseDir,
            Path reportDir,
            String languageId) {
    }

    private JBehaveCliRunner() {
    }

    public static void main(String[] args) throws Exception {
        for (final String arg : args) {
            if ("--help".equals(arg) || "-h".equals(arg)) {
                printUsage();
                return;
            }
        }
        final Config config;
        try {
            config = parseArgs(args);
        } catch (IllegalArgumentException invalid) {
            System.err.println("Error: " + invalid.getMessage());
            printUsage();
            System.exit(2);
            return;
        }

        try {
            run(config);
        } catch (Throwable failure) {
            System.err.println("JBehave execution failed: " + failure.getMessage());
            failure.printStackTrace(System.err);
            System.exit(1);
        }
    }

    /**
     * Parses CLI arguments supporting {@code --plugin-dir} / {@code --stories-dir} flags or positional {@code <pluginDir> <storiesDir>}.
     */
    public static Config parseArgs(String[] args) {
        Path pluginDir = null;
        Path storiesDir = null;
        String storyFilter = null;
        String baseUrl = null;
        String repoId = null;
        String mainHead = null;
        String doltUrl = envOrDefault("MPS_TEST_DOLT_URL", "jdbc:mysql://127.0.0.1:3307/");
        String doltUser = envOrDefault("MPS_TEST_DOLT_USER", "root");
        String doltPassword = envOrDefault("MPS_TEST_DOLT_PASSWORD", "");
        Path mpsHome = pathOrDefault(System.getProperty("mps.test.home"), envOrDefault("MPS_HOME", ""));
        Path serverJar = pathOrDefault(System.getProperty("mps.test.jar"), "");
        Path databaseDir = pathOrDefault(System.getProperty("mps.test.database.dir"), "database");
        Path reportDir = Path.of("target", "jbehave");
        String languageId = null;

        final var positional = new ArrayList<String>();
        for (int i = 0; i < args.length; i++) {
            final String arg = args[i];
            switch (arg) {
                case "-p", "--plugin-dir", "--plugins" -> pluginDir = Path.of(nextValue(args, ++i, arg));
                case "-s", "--stories-dir", "--stories" -> storiesDir = Path.of(nextValue(args, ++i, arg));
                case "--story" -> storyFilter = nextValue(args, ++i, arg);
                case "--base-url" -> baseUrl = nextValue(args, ++i, arg);
                case "--repo-id" -> repoId = nextValue(args, ++i, arg);
                case "--main-head" -> mainHead = nextValue(args, ++i, arg);
                case "--dolt-url" -> doltUrl = nextValue(args, ++i, arg);
                case "--dolt-user" -> doltUser = nextValue(args, ++i, arg);
                case "--dolt-password" -> doltPassword = nextValue(args, ++i, arg);
                case "--mps-home" -> mpsHome = Path.of(nextValue(args, ++i, arg));
                case "--jar" -> serverJar = Path.of(nextValue(args, ++i, arg));
                case "--database-dir" -> databaseDir = Path.of(nextValue(args, ++i, arg));
                case "--report-dir" -> reportDir = Path.of(nextValue(args, ++i, arg));
                case "--language" -> languageId = nextValue(args, ++i, arg);
                default -> {
                    if (arg.startsWith("-")) {
                        throw new IllegalArgumentException("Unknown option: " + arg);
                    }
                    positional.add(arg);
                }
            }
        }
        if (pluginDir == null && !positional.isEmpty()) {
            pluginDir = Path.of(positional.removeFirst());
        }
        if (storiesDir == null && !positional.isEmpty()) {
            storiesDir = Path.of(positional.removeFirst());
        }
        if (!positional.isEmpty()) {
            throw new IllegalArgumentException("Unexpected extra arguments: " + positional);
        }
        if (pluginDir == null && (baseUrl == null || baseUrl.isBlank())) {
            throw new IllegalArgumentException("Provide --plugin-dir <folder> (or positional <pluginDir> <storiesDir>).");
        }
        if (storiesDir == null) {
            throw new IllegalArgumentException("Provide --stories-dir <folder> (or positional <pluginDir> <storiesDir>).");
        }
        return new Config(pluginDir, storiesDir, storyFilter, baseUrl, repoId, mainHead, doltUrl, doltUser, doltPassword,
                mpsHome, serverJar, databaseDir, reportDir, languageId);
    }

    public static void run(Config config) throws Exception {
        final Path storiesRoot = config.storiesDirectory().toAbsolutePath().normalize();
        final List<String> storyPaths = discoverStoryPaths(storiesRoot, config.storyFilter());
        if (storyPaths.isEmpty()) {
            throw new IllegalStateException("No .story files found under " + storiesRoot);
        }

        if (config.baseUrl() != null && !config.baseUrl().isBlank()) {
            if (config.repoId() == null || config.repoId().isBlank() || config.mainHead() == null || config.mainHead().isBlank()) {
                throw new IllegalArgumentException("When using --base-url, also provide --repo-id and --main-head.");
            }
            runStories(config.baseUrl(), config.repoId(), config.mainHead(), storiesRoot, storyPaths, config.reportDir());
            return;
        }

        final Path mpsHome = requireMpsHome(config.mpsHome());
        final Path serverJar = resolveServerJar(config.serverJar());
        final Path dbDir = config.databaseDir().toAbsolutePath().normalize();
        final Path runDir = Files.createDirectories(Path.of("target/integration-runs", "jbehave-" + UUID.randomUUID()).toAbsolutePath());

        final var harnessOptions = new DoltTestHarness.Options(
                runDir,
                config.pluginDirectory(),
                config.doltUrl(),
                config.doltUser(),
                config.doltPassword(),
                mpsHome,
                serverJar,
                dbDir,
                config.languageId());

        try (final var harness = new DoltTestHarness(harnessOptions)) {
            harness.migrateAndProvision();
            harness.start();
            final ScenarioContext.BackendControl control = new ScenarioContext.BackendControl() {
                @Override
                public ScenarioContext.ProvisionedRepository provisionRepository(String repositoryName, String modelName, String languageProvider,
                        boolean samples, String pluginVersion) throws Exception {
                    final var repo = harness.provisionRepository(repositoryName, modelName, languageProvider, samples, pluginVersion);
                    return new ScenarioContext.ProvisionedRepository(repo.repoId(), repo.mainHead());
                }

                @Override
                public String restartWithPluginVersion(String pluginVersion) throws Exception {
                    return harness.restartWithPluginVersion(pluginVersion);
                }

                @Override
                public String defaultPluginVersion() {
                    return harness.defaultPluginVersion();
                }

                @Override
                public String activePluginVersion() {
                    return harness.activePluginVersion();
                }
            };
            runStories(harness.baseUrl(), harness.repoId(), harness.mainHead(), storiesRoot, storyPaths, config.reportDir(), harness.jwtIssuer(), control);
        }
    }

    public static void runStories(String baseUrl, String repoId, String mainHead, Path storiesDir, List<String> storyPaths, Path reportDir) {
        runStories(baseUrl, repoId, mainHead, storiesDir, storyPaths, reportDir, null, null);
    }

    public static void runStories(String baseUrl, String repoId, String mainHead, Path storiesDir, List<String> storyPaths, Path reportDir,
            TestJwtIssuer jwtIssuer, ScenarioContext.BackendControl control) {
        final Path normalizedStoriesDir = storiesDir.toAbsolutePath().normalize();
        final Path normalizedReportDir = reportDir.toAbsolutePath().normalize();
        final var context = new ScenarioContext(baseUrl, repoId, mainHead, jwtIssuer, control);
        final StoryLoader loader = new StoryLoader() {
            @Override
            public String loadResourceAsText(String resourcePath) {
                return loadStoryAsText(resourcePath);
            }

            @Override
            public String loadStoryAsText(String storyPath) {
                try {
                    return Files.readString(normalizedStoriesDir.resolve(storyPath), StandardCharsets.UTF_8);
                } catch (IOException failure) {
                    throw new IllegalStateException("Failed to read story " + storyPath, failure);
                }
            }
        };
        final var reporter = new StoryReporterBuilder() {
            @Override
            public java.io.File outputDirectory() {
                return normalizedReportDir.toFile();
            }
        }.withDefaultFormats().withFormats(Format.CONSOLE, Format.TXT, Format.HTML);
        final Configuration configuration = new MostUsefulConfiguration()
                .useStoryLoader(loader)
                .useStoryReporterBuilder(reporter);

        final InjectableStepsFactory stepsFactory = new InstanceStepsFactory(
                configuration,
                context,
                new ServerAndBranchSteps(context),
                new ModelAndEditSteps(context),
                new AssertionSteps(context),
                new PublicationAndMergeSteps(context),
                new HttpContractSteps(context),
                new BenchmarkSteps(context),
                new SecuritySteps(context));

        final Embedder embedder = new Embedder();
        embedder.useConfiguration(configuration);
        embedder.useStepsFactory(stepsFactory);
        embedder.embedderControls()
                .doGenerateViewAfterStories(true)
                .doIgnoreFailureInStories(false)
                .doIgnoreFailureInView(false);
        embedder.runStoriesAsPaths(storyPaths);
    }

    public static List<String> discoverStoryPaths(Path storiesDir, String filter) throws IOException {
        final Path normalized = storiesDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(normalized)) {
            throw new IllegalArgumentException("Stories folder does not exist: " + normalized);
        }
        try (final var walk = Files.walk(normalized)) {
            return walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".story"))
                    .filter(path -> filter == null || filter.isBlank() || path.toString().contains(filter))
                    .sorted(Comparator.comparing(Path::toString))
                    .map(path -> normalized.relativize(path).toString().replace('\\', '/'))
                    .toList();
        }
    }

    private static Path requireMpsHome(Path configured) {
        if (configured != null && Files.isDirectory(configured)) {
            return configured;
        }
        throw new IllegalStateException("MPS installation not found. Set MPS_HOME or pass --mps-home <path>.");
    }

    private static Path resolveServerJar(Path configured) throws IOException {
        if (configured != null && Files.isRegularFile(configured)) {
            return configured;
        }
        final Path target = Path.of("target").toAbsolutePath().normalize();
        if (Files.isDirectory(target)) {
            try (final var entries = Files.list(target)) {
                final var jar = entries.filter(Files::isRegularFile)
                        .filter(p -> {
                            final String name = p.getFileName().toString();
                            return name.endsWith(".jar") && !name.startsWith("original-") && !name.endsWith("-sources.jar");
                        })
                        .findFirst();
                if (jar.isPresent()) {
                    return jar.get();
                }
            }
        }
        throw new IllegalStateException("Server JAR not found under target/. Build with 'mvn package -DskipTests' or pass --jar <path>.");
    }

    private static Path pathOrDefault(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return Path.of(primary);
        }
        if (fallback != null && !fallback.isBlank()) {
            return Path.of(fallback);
        }
        return null;
    }

    private static String envOrDefault(String key, String fallback) {
        final String val = System.getenv(key);
        return val == null || val.isBlank() ? fallback : val;
    }

    private static String nextValue(String[] args, int index, String flag) {
        if (index >= args.length) {
            throw new IllegalArgumentException("Missing value for " + flag);
        }
        return args[index];
    }

    private static void printUsage() {
        System.out.println("""
                Usage:
                  JBehaveCliRunner --plugin-dir <dir> --stories-dir <dir> [options]
                  JBehaveCliRunner <pluginDir> <storiesDir> [options]

                Options:
                  -p, --plugin-dir <dir>   Folder containing language plugin JAR(s)
                  -s, --stories-dir <dir>  Folder containing .story files
                  --story <substring>      Run only stories whose path contains <substring>
                  --language <providerId>  Language provider ID for initial repo provisioning
                  --dolt-url <jdbcUrl>     Dolt SQL server URL (default: MPS_TEST_DOLT_URL or jdbc:mysql://127.0.0.1:3307/)
                  --dolt-user <user>       Dolt username (default: root)
                  --dolt-password <pass>   Dolt password
                  --mps-home <dir>         JetBrains MPS 2026.1.2 directory (default: MPS_HOME)
                  --jar <path>             Server JAR path (default: target/mps-web-backend-*.jar)
                  --database-dir <dir>     Liquibase database changelog directory (default: database)
                  --base-url <url>         Target an already-running server instead of launching DoltTestHarness
                  --repo-id <uuid>         Repository ID when using --base-url
                  --main-head <uuid>       Main branch head commit ID when using --base-url
                  --report-dir <dir>       JBehave report output directory (default: target/jbehave)
                """);
    }
}
