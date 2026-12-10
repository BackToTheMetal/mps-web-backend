package org.mps.server.cucumber;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.DirectoryResourceAccessor;
import org.mps.server.MpsServerApplication;
import org.mps.server.model.JsonCodec;
import org.mps.server.mps.LanguageProvider;

/**
 * Manages an isolated ephemeral Dolt database and backend server process for Cucumber runs.
 */
public final class DoltTestHarness implements AutoCloseable {
    private static final Pattern SERVER_PORT = Pattern.compile("Tomcat started on port (\\d+)");
    private HttpClient http;

    public record Options(
            Path workDirectory,
            Path pluginDirectory,
            String doltUrl,
            String doltUser,
            String doltPassword,
            Path mpsHome,
            Path serverJar,
            Path databaseDir,
            String languageId) {
    }

    public record ProvisionedRepo(
            String repoId,
            String mainHead) {
    }

    record PluginBundle(
            Path effectivePluginDir,
            Path mindmapHome,
            String version) {
    }

    private final Options options;
    private final String database = "mps_web_backend_jb_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    private final String defaultPluginVersion;
    private Path effectivePluginDir;
    private Path detectedMindmapHome;
    private String activePluginVersion;
    private final String effectiveLanguageId;
    private TestJwtIssuer jwtIssuer;
    private Process server;
    private String baseUrl;
    private String repoId;
    private String mainHead;
    private int startCount;

    public DoltTestHarness(Options options) throws Exception {
        this.options = Objects.requireNonNull(options, "options");
        if (options.doltUrl() == null || options.doltUrl().isBlank()) {
            throw new IllegalStateException("Set MPS_TEST_DOLT_URL or pass --dolt-url to run integration features against Dolt.");
        }
        Files.createDirectories(options.workDirectory());
        final PluginBundle bundle = resolvePluginBundle(options.pluginDirectory(), null, options.workDirectory().resolve("plugins-staged-default"));
        this.defaultPluginVersion = bundle.version();
        this.activePluginVersion = bundle.version();
        this.effectivePluginDir = bundle.effectivePluginDir();
        this.detectedMindmapHome = bundle.mindmapHome();
        this.effectiveLanguageId = resolveLanguageId(options.languageId(), this.effectivePluginDir, this.detectedMindmapHome);
        executeAdmin("CREATE DATABASE " + database);
    }

    public void migrateAndProvision() throws Exception {
        try (final var connection = DriverManager.getConnection(databaseUrl(), options.doltUser(), options.doltPassword());
             final var resources = new DirectoryResourceAccessor(options.databaseDir())) {
            try (final var stmt = connection.createStatement()) {
                stmt.execute("SET SESSION dolt_transaction_commit = 0");
            }
            final var target = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            target.setDatabaseChangeLogTableName("changelog");
            target.setDatabaseChangeLogLockTableName("changelog_lock");
            try (final var liquibase = new Liquibase("changelog-dolt.xml", resources, target)) {
                liquibase.update(new Contexts(), new LabelExpression());
            }
        }

        final boolean withSamples = effectiveLanguageId != null && !effectiveLanguageId.isBlank();
        final ProvisionedRepo provisioned = provisionRepository("Cucumber Test Repo", null, effectiveLanguageId, withSamples, activePluginVersion);
        this.repoId = provisioned.repoId();
        this.mainHead = provisioned.mainHead();
    }

    public ProvisionedRepo provisionRepository(String repositoryName, String modelName, String languageId, boolean samples, String pluginVersion)
            throws Exception {
        final PluginBundle bundle = resolvePluginBundle(options.pluginDirectory(), pluginVersion,
                options.workDirectory().resolve("plugins-staged-" + (pluginVersion == null ? "default" : pluginVersion) + "-" + UUID.randomUUID().toString().substring(0, 6)));
        final Path run = options.workDirectory().resolve("provision-" + UUID.randomUUID().toString().substring(0, 8));
        final var args = new ArrayList<>(List.of("--provision", "--repository=" + repositoryName));
        if (modelName != null && !modelName.isBlank()) {
            args.add("--model=" + modelName);
        }
        if (languageId != null && !languageId.isBlank()) {
            args.add("--language=" + languageId);
            if (samples) {
                args.add("--samples");
            }
        }
        final Process provisioner = launch(run, args, bundle.effectivePluginDir(), bundle.mindmapHome());
        if (!provisioner.waitFor(90, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Provisioning timed out.");
        }
        final String log = Files.readString(run.resolve("server.log"));
        if (provisioner.exitValue() != 0) {
            throw new IllegalStateException("Provisioning failed (exit " + provisioner.exitValue() + "):\n" + log);
        }
        final String lastLine = log.lines().filter(l -> l.startsWith("{")).reduce((a, b) -> b)
                .orElseThrow(() -> new IllegalStateException("Provisioning did not output repository JSON:\n" + log));
        final var parsed = JsonCodec.MAPPER.readTree(lastLine);
        final String createdRepoId = parsed.path("repository").asText();
        final String createdHead = parsed.path("branch").path("head").asText();
        seedBootstrapAdminAcl(createdRepoId);
        return new ProvisionedRepo(createdRepoId, createdHead);
    }

    public String defaultPluginVersion() {
        return defaultPluginVersion;
    }

    public String activePluginVersion() {
        return activePluginVersion;
    }

    public String restartWithPluginVersion(String pluginVersion) throws Exception {
        if (server != null && server.isAlive()) {
            server.destroyForcibly();
            server.waitFor(15, TimeUnit.SECONDS);
        }
        final PluginBundle bundle = resolvePluginBundle(options.pluginDirectory(), pluginVersion,
                options.workDirectory().resolve("plugins-staged-" + (pluginVersion == null ? "default" : pluginVersion) + "-" + (++startCount)));
        this.effectivePluginDir = bundle.effectivePluginDir();
        this.detectedMindmapHome = bundle.mindmapHome();
        this.activePluginVersion = bundle.version();
        start();
        return baseUrl;
    }

    public void start() throws Exception {
        if (jwtIssuer == null) {
            jwtIssuer = new TestJwtIssuer();
        }
        final Path live = Files.createDirectories(options.workDirectory().resolve("live-" + (++startCount)));
        final Path log = live.resolve("server.log");
        server = launch(live, List.of(
                "--server.port=0",
                "--mps.server.security.enabled=true",
                "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=" + jwtIssuer.jwksUri()),
                effectivePluginDir, detectedMindmapHome);
        final long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (System.nanoTime() < deadline) {
            if (!server.isAlive()) {
                throw new IllegalStateException("Server exited early:\n" + Files.readString(log));
            }
            final String content = Files.readString(log);
            final var matcher = SERVER_PORT.matcher(content);
            if (matcher.find()) {
                baseUrl = "http://127.0.0.1:" + matcher.group(1);
                try {
                    if (http == null) {
                        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
                    }
                    final var res = http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/health")).GET().build(),
                            HttpResponse.BodyHandlers.ofString());
                    if (res.statusCode() == 200) {
                        return;
                    }
                } catch (IOException ignored) {
                }
            }
            Thread.sleep(150);
        }
        throw new IllegalStateException("Server did not start in time. Log:\n" + Files.readString(log));
    }

    public String baseUrl() {
        return baseUrl;
    }

    public String repoId() {
        return repoId;
    }

    public String mainHead() {
        return mainHead;
    }

    public TestJwtIssuer jwtIssuer() {
        return jwtIssuer;
    }

    private void seedBootstrapAdminAcl(String targetRepoId) throws SQLException {
        try (final var connection = DriverManager.getConnection(databaseUrl(), options.doltUser(), options.doltPassword());
             final var stmt = connection.prepareStatement(
                     "REPLACE INTO catalog_acl (id, repo_id, subject_type, subject_id, scope_type, permission) VALUES (?, ?, 'GROUP', 'mps-admins', 'REPOSITORY', 'ADMIN')")) {
            stmt.setString(1, UUID.randomUUID().toString());
            stmt.setString(2, targetRepoId);
            stmt.executeUpdate();
        }
    }

    private Process launch(Path run, List<String> appArgs, Path pluginDir, Path mindmapHome) throws IOException {
        Files.createDirectories(run);
        final Path sdk = options.mpsHome().toAbsolutePath().normalize();
        final Path jar = options.serverJar().toAbsolutePath().normalize();
        final Path macJava = sdk.resolve("jbr/Contents/Home/bin/java");
        final Path flatJava = sdk.resolve(System.getProperty("os.name").startsWith("Windows") ? "jbr/bin/java.exe" : "jbr/bin/java");
        final String java = (Files.isRegularFile(macJava) ? macJava : flatJava).toString();

        final var cmd = new ArrayList<>(List.of(java, "--enable-native-access=ALL-UNNAMED", "-ea", "-Djava.awt.headless=true",
                "-Didea.home.path=" + sdk, "-Didea.system.path=" + run.resolve("system"), "-Didea.config.path=" + run.resolve("config"),
                "-Didea.plugins.path=" + run.resolve("plugins"), "-Didea.log.path=" + run, "-Djava.io.tmpdir=" + run, "-Xmx768m",
                "-cp", String.join(File.pathSeparator, jar.toString(), jar.getParent().resolve("lib") + File.separator + "*",
                        sdk.resolve("lib") + File.separator + "*", sdk.resolve("lib/mpsant") + File.separator + "*"),
                MpsServerApplication.class.getName()));
        cmd.addAll(appArgs);

        final var builder = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(run.resolve("server.log").toFile());
        final Map<String, String> env = builder.environment();
        env.put("MPS_SERVER_DATABASE_URL", databaseUrl());
        env.put("MPS_SERVER_DATABASE_USER", options.doltUser());
        env.put("MPS_SERVER_DATABASE_PASSWORD", options.doltPassword());
        env.put("MPS_SERVER_DOLT_DATABASE", database);
        env.put("MPS_SERVER_PLUGIN_DIRECTORY", pluginDir == null ? "" : pluginDir.toString());
        if (mindmapHome != null) {
            env.put("MINDMAP_HOME", mindmapHome.toString());
        }
        return builder.start();
    }

    private static final Pattern VERSION_DIR = Pattern.compile("v(\\d+)");

    static PluginBundle resolvePluginBundle(Path requested, String requestedVersion, Path stagingDir) throws IOException {
        if (requested == null) {
            return new PluginBundle(null, null, null);
        }
        final Path normalized = requested.toAbsolutePath().normalize();
        if (!Files.isDirectory(normalized)) {
            throw new IllegalArgumentException("Plugin folder does not exist: " + normalized);
        }
        if (hasPluginJars(normalized)) {
            return new PluginBundle(normalized, resolveMindmapHome(normalized, normalized, false), null);
        }

        final List<Path> versionDirs;
        try (final var walk = Files.walk(normalized, 3)) {
            versionDirs = walk.filter(Files::isDirectory)
                    .filter(dir -> VERSION_DIR.matcher(dir.getFileName().toString()).matches())
                    .sorted((a, b) -> Integer.compare(parseVersionNumber(a.getFileName().toString()), parseVersionNumber(b.getFileName().toString())))
                    .toList();
        }

        if (!versionDirs.isEmpty()) {
            final String chosenVersion = (requestedVersion == null || requestedVersion.isBlank())
                    ? versionDirs.getLast().getFileName().toString()
                    : requestedVersion.strip();
            final List<Path> matchingDirs = versionDirs.stream()
                    .filter(dir -> chosenVersion.equals(dir.getFileName().toString()))
                    .toList();
            if (matchingDirs.isEmpty()) {
                throw new IllegalArgumentException("Plugin version '" + chosenVersion + "' not found under " + normalized);
            }
            final var jars = new ArrayList<Path>();
            Path mindmapHome = null;
            for (final Path dir : matchingDirs) {
                try (final var walk = Files.walk(dir, 3)) {
                    walk.filter(Files::isRegularFile)
                            .filter(DoltTestHarness::isDeployablePluginJar)
                            .sorted()
                            .forEach(jars::add);
                }
                if (mindmapHome == null) {
                    mindmapHome = findMindmapHomeUnder(dir);
                }
            }
            if (jars.isEmpty()) {
                throw new IllegalArgumentException("No compiled plugin JARs found for version '" + chosenVersion + "' under " + normalized);
            }
            stagePluginJars(stagingDir, jars);
            return new PluginBundle(stagingDir, mindmapHome, chosenVersion);
        }

        // Support parent plugin folders (e.g. src/test/resources/plugin) containing nested <name>/target/*.jar artifacts
        final List<Path> nestedJars;
        try (final var walk = Files.walk(normalized, 3)) {
            nestedJars = walk.filter(Files::isRegularFile)
                    .filter(DoltTestHarness::isDeployablePluginJar)
                    .sorted()
                    .toList();
        }
        if (nestedJars.isEmpty()) {
            return new PluginBundle(normalized, resolveMindmapHome(normalized, normalized, true), null);
        }
        stagePluginJars(stagingDir, nestedJars);
        return new PluginBundle(stagingDir, resolveMindmapHome(normalized, stagingDir, true), null);
    }

    private static int parseVersionNumber(String name) {
        final var matcher = VERSION_DIR.matcher(name);
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static void stagePluginJars(Path stagingDir, List<Path> jars) throws IOException {
        if (Files.isDirectory(stagingDir)) {
            try (final var existing = Files.list(stagingDir)) {
                for (final Path entry : existing.toList()) {
                    Files.deleteIfExists(entry);
                }
            }
        }
        Files.createDirectories(stagingDir);
        for (final Path jar : jars) {
            Files.copy(jar, stagingDir.resolve(jar.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean hasPluginJars(Path dir) throws IOException {
        try (final var entries = Files.list(dir)) {
            return entries.anyMatch(DoltTestHarness::isDeployablePluginJar);
        }
    }

    private static boolean isDeployablePluginJar(Path path) {
        final String name = path.getFileName().toString();
        return Files.isRegularFile(path) && name.endsWith(".jar")
                && !name.startsWith("original-")
                && !name.endsWith("-sources.jar")
                && !name.endsWith("-javadoc.jar");
    }

    private static Path resolveMindmapHome(Path requestedPluginDir, Path effectivePluginDir, boolean allowEnvOverride) throws IOException {
        if (allowEnvOverride) {
            final String configured = System.getenv().getOrDefault("MPS_TEST_MINDMAP_HOME", System.getenv().getOrDefault("MINDMAP_HOME", ""));
            if (!configured.isBlank()) {
                final Path path = Path.of(configured).toAbsolutePath().normalize();
                if (Files.isRegularFile(path.resolve(".mps/modules.xml"))) {
                    return path;
                }
            }
        }
        for (final Path root : List.of(effectivePluginDir, requestedPluginDir)) {
            final Path found = findMindmapHomeUnder(root);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static Path findMindmapHomeUnder(Path root) throws IOException {
        if (root == null || !Files.isDirectory(root)) {
            return null;
        }
        final Path targetMps = root.resolve("target/mps");
        if (Files.isRegularFile(targetMps.resolve(".mps/modules.xml"))) {
            return targetMps;
        }
        try (final var walk = Files.walk(root, 4)) {
            return walk.filter(Files::isDirectory)
                    .filter(dir -> Files.isRegularFile(dir.resolve(".mps/modules.xml")))
                    .findFirst()
                    .orElse(null);
        }
    }

    private static String resolveLanguageId(String explicit, Path effectivePluginDir, Path mindmapHome) {
        if (explicit != null && !explicit.isBlank()) {
            return explicit.strip();
        }
        final String env = System.getenv().getOrDefault("MPS_TEST_LANGUAGE", "");
        if (!env.isBlank()) {
            return env.strip();
        }
        if (effectivePluginDir != null && Files.isDirectory(effectivePluginDir)) {
            try (final var jars = Files.list(effectivePluginDir)) {
                final URL[] urls = jars.filter(DoltTestHarness::isDeployablePluginJar)
                        .map(p -> {
                            try {
                                return p.toUri().toURL();
                            } catch (IOException e) {
                                throw new IllegalStateException(e);
                            }
                        })
                        .toArray(URL[]::new);
                if (urls.length > 0) {
                    if (mindmapHome != null) {
                        System.setProperty("mps.mindmap.home", mindmapHome.toString());
                    }
                    try (final var loader = new URLClassLoader(urls, LanguageProvider.class.getClassLoader())) {
                        final var discovered = ServiceLoader.load(LanguageProvider.class, loader).findFirst();
                        if (discovered.isPresent()) {
                            return discovered.get().id();
                        }
                    }
                }
            } catch (Exception | ServiceConfigurationError ignored) {
                if (mindmapHome != null) {
                    return "mindmap";
                }
            }
        }
        return mindmapHome != null ? "mindmap" : "";
    }

    private String databaseUrl() {
        final String rootUrl = options.doltUrl();
        final int query = rootUrl.indexOf('?');
        final String prefix = query == -1 ? rootUrl : rootUrl.substring(0, query);
        final String params = query == -1 ? "?sessionVariables=dolt_transaction_commit=0" : rootUrl.substring(query);
        return prefix.substring(0, prefix.lastIndexOf('/') + 1) + database + params;
    }

    private void executeAdmin(String sql) throws SQLException {
        try (final var connection = DriverManager.getConnection(options.doltUrl(), options.doltUser(), options.doltPassword());
             final var stmt = connection.createStatement()) {
            stmt.execute(sql);
        }
    }

    @Override
    public void close() throws Exception {
        try {
            if (server != null && server.isAlive()) {
                server.destroyForcibly();
                server.waitFor(15, TimeUnit.SECONDS);
            }
            if (jwtIssuer != null) {
                jwtIssuer.close();
            }
        } finally {
            executeAdmin("DROP DATABASE IF EXISTS " + database);
        }
    }
}
