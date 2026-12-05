package org.mps.server.jbehave;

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
 * Manages an isolated ephemeral Dolt database and backend server process for JBehave runs.
 */
public final class DoltTestHarness implements AutoCloseable {
    private static final Pattern SERVER_PORT = Pattern.compile("Tomcat started on port (\\d+)");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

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

    private final Options options;
    private final String database = "mps_web_backend_jb_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    private final Path effectivePluginDir;
    private final Path detectedMindmapHome;
    private final String effectiveLanguageId;
    private TestJwtIssuer jwtIssuer;
    private Process server;
    private String baseUrl;
    private String repoId;
    private String mainHead;

    public DoltTestHarness(Options options) throws Exception {
        this.options = Objects.requireNonNull(options, "options");
        if (options.doltUrl() == null || options.doltUrl().isBlank()) {
            throw new IllegalStateException("Set MPS_TEST_DOLT_URL or pass --dolt-url to run integration stories against Dolt.");
        }
        Files.createDirectories(options.workDirectory());
        this.effectivePluginDir = resolvePluginDirectory(options.pluginDirectory(), options.workDirectory().resolve("plugins-staged"));
        this.detectedMindmapHome = resolveMindmapHome(options.pluginDirectory(), this.effectivePluginDir);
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

        final Path run = options.workDirectory().resolve("provision");
        final var args = new ArrayList<>(List.of("--provision", "--repository=JBehave Test Repo"));
        if (effectiveLanguageId != null && !effectiveLanguageId.isBlank()) {
            args.add("--language=" + effectiveLanguageId);
            args.add("--samples");
        }
        final Process provisioner = launch(run, args);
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
        this.repoId = parsed.path("repository").asText();
        this.mainHead = parsed.path("branch").path("head").asText();
        seedBootstrapAdminAcl();
    }

    public void start() throws Exception {
        jwtIssuer = new TestJwtIssuer();
        final Path live = Files.createDirectories(options.workDirectory().resolve("live"));
        final Path log = live.resolve("server.log");
        server = launch(live, List.of(
                "--server.port=0",
                "--mps.server.security.enabled=true",
                "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=" + jwtIssuer.jwksUri()));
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
                    final var res = HTTP.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/health")).GET().build(),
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

    private void seedBootstrapAdminAcl() throws SQLException {
        try (final var connection = DriverManager.getConnection(databaseUrl(), options.doltUser(), options.doltPassword());
             final var stmt = connection.prepareStatement(
                     "REPLACE INTO catalog_acl (id, repo_id, subject_type, subject_id, scope_type, permission) VALUES (?, ?, 'GROUP', 'mps-admins', 'REPOSITORY', 'ADMIN')")) {
            stmt.setString(1, UUID.randomUUID().toString());
            stmt.setString(2, repoId);
            stmt.executeUpdate();
        }
    }

    private Process launch(Path run, List<String> appArgs) throws IOException {
        Files.createDirectories(run);
        final Path sdk = options.mpsHome().toAbsolutePath().normalize();
        final Path jar = options.serverJar().toAbsolutePath().normalize();
        final String java = sdk.resolve(System.getProperty("os.name").startsWith("Windows") ? "jbr/bin/java.exe" : "jbr/bin/java").toString();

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
        env.put("MPS_SERVER_PLUGIN_DIRECTORY", effectivePluginDir == null ? "" : effectivePluginDir.toString());
        if (detectedMindmapHome != null) {
            env.put("MINDMAP_HOME", detectedMindmapHome.toString());
        }
        return builder.start();
    }

    private static Path resolvePluginDirectory(Path requested, Path stagingDir) throws IOException {
        if (requested == null) {
            return null;
        }
        final Path normalized = requested.toAbsolutePath().normalize();
        if (!Files.isDirectory(normalized)) {
            throw new IllegalArgumentException("Plugin folder does not exist: " + normalized);
        }
        if (hasPluginJars(normalized)) {
            return normalized;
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
            return normalized;
        }
        Files.createDirectories(stagingDir);
        for (final Path jar : nestedJars) {
            Files.copy(jar, stagingDir.resolve(jar.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return stagingDir;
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

    private static Path resolveMindmapHome(Path requestedPluginDir, Path effectivePluginDir) throws IOException {
        final String configured = System.getenv().getOrDefault("MPS_TEST_MINDMAP_HOME", System.getenv().getOrDefault("MINDMAP_HOME", ""));
        if (!configured.isBlank()) {
            final Path path = Path.of(configured).toAbsolutePath().normalize();
            if (Files.isRegularFile(path.resolve(".mps/modules.xml"))) {
                return path;
            }
        }
        for (final Path root : List.of(effectivePluginDir, requestedPluginDir)) {
            if (root == null || !Files.isDirectory(root)) {
                continue;
            }
            try (final var walk = Files.walk(root, 4)) {
                final var found = walk.filter(Files::isDirectory)
                        .filter(dir -> Files.isRegularFile(dir.resolve(".mps/modules.xml")))
                        .findFirst();
                if (found.isPresent()) {
                    return found.get();
                }
            }
        }
        return null;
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
