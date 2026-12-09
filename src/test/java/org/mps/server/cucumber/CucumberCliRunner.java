package org.mps.server.cucumber;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import io.cucumber.core.backend.ObjectFactory;
import io.cucumber.core.feature.FeatureWithLines;
import io.cucumber.core.feature.GluePath;
import io.cucumber.core.options.RuntimeOptionsBuilder;
import io.cucumber.core.runtime.Runtime;
import io.cucumber.plugin.EventListener;
import io.cucumber.plugin.event.TestCaseFinished;

/**
 * Command-line and programmatic Cucumber feature runner taking a language plugin folder and a Cucumber features folder.
 */
public final class CucumberCliRunner {
    public record Config(
            Path pluginDirectory,
            Path featuresDirectory,
            String featureFilter,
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

    private CucumberCliRunner() {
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
            System.err.println("Cucumber execution failed: " + failure.getMessage());
            failure.printStackTrace(System.err);
            System.exit(1);
        }
    }

    /**
     * Parses CLI arguments supporting {@code --plugin-dir} / {@code --features-dir} flags or positional {@code <pluginDir> <featuresDir>}.
     */
    public static Config parseArgs(String[] args) {
        Path pluginDir = null;
        Path featuresDir = null;
        String featureFilter = null;
        String baseUrl = null;
        String repoId = null;
        String mainHead = null;
        String doltUrl = envOrDefault("MPS_TEST_DOLT_URL", "jdbc:mysql://127.0.0.1:3307/");
        String doltUser = envOrDefault("MPS_TEST_DOLT_USER", "root");
        String doltPassword = envOrDefault("MPS_TEST_DOLT_PASSWORD", "");
        Path mpsHome = pathOrDefault(System.getProperty("mps.test.home"), envOrDefault("MPS_HOME", ""));
        Path serverJar = pathOrDefault(System.getProperty("mps.test.jar"), "");
        Path databaseDir = pathOrDefault(System.getProperty("mps.test.database.dir"), "database");
        Path reportDir = Path.of("target", "cucumber");
        String languageId = null;

        final var positional = new ArrayList<String>();
        for (int i = 0; i < args.length; i++) {
            final String arg = args[i];
            switch (arg) {
                case "-p", "--plugin-dir", "--plugins" -> pluginDir = Path.of(nextValue(args, ++i, arg));
                case "-f", "--features-dir", "--features" -> featuresDir = Path.of(nextValue(args, ++i, arg));
                case "--feature" -> featureFilter = nextValue(args, ++i, arg);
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
        if (featuresDir == null && !positional.isEmpty()) {
            featuresDir = Path.of(positional.removeFirst());
        }
        if (!positional.isEmpty()) {
            throw new IllegalArgumentException("Unexpected extra arguments: " + positional);
        }
        if (pluginDir == null && (baseUrl == null || baseUrl.isBlank())) {
            throw new IllegalArgumentException("Provide --plugin-dir <folder> (or positional <pluginDir> <featuresDir>).");
        }
        if (featuresDir == null) {
            throw new IllegalArgumentException("Provide --features-dir <folder> (or positional <pluginDir> <featuresDir>).");
        }
        return new Config(pluginDir, featuresDir, featureFilter, baseUrl, repoId, mainHead, doltUrl, doltUser, doltPassword,
                mpsHome, serverJar, databaseDir, reportDir, languageId);
    }

    public static void run(Config config) throws Exception {
        final Path featuresRoot = config.featuresDirectory().toAbsolutePath().normalize();
        final List<String> featurePaths = discoverFeaturePaths(featuresRoot, config.featureFilter());
        if (featurePaths.isEmpty()) {
            throw new IllegalStateException("No .feature files found under " + featuresRoot);
        }

        if (config.baseUrl() != null && !config.baseUrl().isBlank()) {
            if (config.repoId() == null || config.repoId().isBlank() || config.mainHead() == null || config.mainHead().isBlank()) {
                throw new IllegalArgumentException("When using --base-url, also provide --repo-id and --main-head.");
            }
            runFeatures(featuresRoot, featurePaths, config.reportDir(),
                    () -> new ScenarioContext(config.baseUrl(), config.repoId(), config.mainHead()), false);
            return;
        }

        final Path mpsHome = requireMpsHome(config.mpsHome());
        final Path serverJar = resolveServerJar(config.serverJar());
        final Path dbDir = config.databaseDir().toAbsolutePath().normalize();
        final Path runDir = Files.createDirectories(Path.of("target/integration-runs", "cucumber-" + UUID.randomUUID()).toAbsolutePath());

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
            runFeatures(featuresRoot, featurePaths, config.reportDir(),
                    () -> new ScenarioContext(harness.baseUrl(), harness.repoId(), harness.mainHead(), harness.jwtIssuer(), control), false);
        }
    }

    static int runFeatures(Path featuresDir, List<String> featurePaths, Path reportDir,
            Supplier<ScenarioContext> newContext, boolean dryRun) throws IOException {
        final Path reports = Files.createDirectories(reportDir.toAbsolutePath().normalize());
        // The migration scenarios restart the shared server, so run scenarios serially.
        final var options = new RuntimeOptionsBuilder()
                .addGlue(GluePath.parse(ScenarioContext.class.getPackageName()))
                .addPluginName("progress")
                .addPluginName("summary")
                .addPluginName("html:" + reports.resolve("cucumber.html"))
                .addPluginName("json:" + reports.resolve("cucumber.json"))
                .addPluginName("junit:" + reports.resolve("cucumber.xml"))
                .setMonochrome()
                .setDryRun(dryRun)
                .setThreads(1);
        for (final String featurePath : featurePaths) {
            options.addFeature(FeatureWithLines.create(featuresDir.resolve(featurePath).toUri(), List.of()));
        }

        final var scenarios = new AtomicInteger();
        final EventListener countScenarios = publisher -> publisher.registerHandlerFor(TestCaseFinished.class, event -> scenarios.incrementAndGet());
        final var factory = new ScenarioObjects(newContext);
        final var runtime = Runtime.builder()
                .withRuntimeOptions(options.build())
                .withObjectFactorySupplier(() -> factory)
                .withAdditionalPlugins(countScenarios)
                .build();
        runtime.run();
        if (runtime.exitStatus() != 0) {
            throw new IllegalStateException("Cucumber features failed. See reports in " + reports);
        }
        if (scenarios.get() == 0) {
            throw new IllegalStateException("Cucumber found no scenarios under " + featuresDir);
        }
        return scenarios.get();
    }

    private static final class ScenarioObjects implements ObjectFactory {
        private final Supplier<ScenarioContext> newContext;
        private final Map<Class<?>, Object> steps = new HashMap<>();
        private ScenarioContext context;

        ScenarioObjects(Supplier<ScenarioContext> newContext) {
            this.newContext = newContext;
        }

        @Override
        public boolean addClass(Class<?> glueClass) {
            return true;
        }

        @Override
        public void start() {
            context = newContext.get();
        }

        @Override
        public void stop() {
            steps.clear();
            context = null;
        }

        @Override
        public <T> T getInstance(Class<T> glueClass) {
            return glueClass.cast(glueClass == ScenarioContext.class ? context : steps.computeIfAbsent(glueClass, this::createStep));
        }

        private Object createStep(Class<?> glueClass) {
            try {
                return glueClass.getConstructor(ScenarioContext.class).newInstance(context);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Cannot construct Cucumber glue " + glueClass.getName(), failure);
            }
        }
    }

    public static List<String> discoverFeaturePaths(Path featuresDir, String filter) throws IOException {
        final Path normalized = featuresDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(normalized)) {
            throw new IllegalArgumentException("Features folder does not exist: " + normalized);
        }
        try (final var walk = Files.walk(normalized)) {
            return walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".feature"))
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
                  CucumberCliRunner --plugin-dir <dir> --features-dir <dir> [options]
                  CucumberCliRunner <pluginDir> <featuresDir> [options]

                Options:
                  -p, --plugin-dir <dir>   Folder containing language plugin JAR(s)
                  -f, --features-dir <dir> Folder containing .feature files
                  --feature <substring>   Run only features whose path contains <substring>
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
                  --report-dir <dir>       Cucumber report output directory (default: target/cucumber)
                """);
    }
}
