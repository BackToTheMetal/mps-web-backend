package org.mps.server.karate;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.net.URI;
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

final class DoltTestHarness implements AutoCloseable {
    private static final Pattern SERVER_PORT = Pattern.compile("Tomcat started on port (\\d+)");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private final String rootUrl;
    private final String user;
    private final String password;
    private final String database = "mps_web_backend_it_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    private final Path directory;
    private Process server;
    private String baseUrl;
    private String repoId;
    private String mainHead;

    DoltTestHarness(Path directory) throws Exception {
        this.directory = directory;
        this.rootUrl = System.getenv().getOrDefault("MPS_TEST_DOLT_URL", "");
        assumeTrue(!rootUrl.isBlank(), "Set MPS_TEST_DOLT_URL to run Karate integration tests against Dolt.");
        this.user = System.getenv().getOrDefault("MPS_TEST_DOLT_USER", "root");
        this.password = System.getenv().getOrDefault("MPS_TEST_DOLT_PASSWORD", "");
        executeAdmin("CREATE DATABASE " + database);
    }

    void migrateAndProvision() throws Exception {
        final Path dbDir = Path.of(System.getProperty("mps.test.database.dir"));
        try (final var connection = DriverManager.getConnection(databaseUrl(), user, password);
             final var resources = new DirectoryResourceAccessor(dbDir)) {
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

        final Path run = directory.resolve("provision");
        final var args = new ArrayList<>(List.of("--provision", "--repository=Karate Test Repo"));
        if (!pluginDirectory().isBlank()) {
            args.add("--language=mindmap");
            args.add("--samples");
        }
        final Process provisioner = launch(run, args);
        assertTrue(provisioner.waitFor(90, TimeUnit.SECONDS), "Provisioning timed out.");
        final String log = Files.readString(run.resolve("server.log"));
        assertEquals(0, provisioner.exitValue(), log);
        final String lastLine = log.lines().filter(l -> l.startsWith("{")).reduce((a, b) -> b).orElseThrow(() -> new IllegalStateException(log));
        final var parsed = JsonCodec.MAPPER.readTree(lastLine);
        this.repoId = parsed.path("repository").asText();
        this.mainHead = parsed.path("branch").path("head").asText();
    }

    void start() throws Exception {
        final Path live = Files.createDirectories(directory.resolve("live"));
        final Path log = live.resolve("server.log");
        server = launch(live, List.of("--server.port=0"));
        final long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (System.nanoTime() < deadline) {
            if (!server.isAlive()) {
                throw new IllegalStateException(Files.readString(log));
            }
            final String content = Files.readString(log);
            final var matcher = SERVER_PORT.matcher(content);
            if (matcher.find()) {
                baseUrl = "http://127.0.0.1:" + matcher.group(1);
                try {
                    final var res = HTTP.send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/health")).GET().build(), HttpResponse.BodyHandlers.ofString());
                    if (res.statusCode() == 200) {
                        return;
                    }
                } catch (IOException ignored) {
                }
            }
            Thread.sleep(150);
        }
        fail("Server did not start in time. Log:\n" + Files.readString(log));
    }

    String baseUrl() {
        return baseUrl;
    }

    String repoId() {
        return repoId;
    }

    String mainHead() {
        return mainHead;
    }

    private Process launch(Path run, List<String> appArgs) throws IOException {
        Files.createDirectories(run);
        final Path sdk = Path.of(System.getProperty("mps.test.home"));
        final Path jar = Path.of(System.getProperty("mps.test.jar")).toAbsolutePath();
        final String java = sdk.resolve(System.getProperty("os.name").startsWith("Windows") ? "jbr/bin/java.exe" : "jbr/bin/java").toString();

        final var cmd = new ArrayList<>(List.of(java, "--enable-native-access=ALL-UNNAMED", "-ea", "-Djava.awt.headless=true", "-Didea.home.path=" + sdk,
                "-Didea.system.path=" + run.resolve("system"), "-Didea.config.path=" + run.resolve("config"), "-Didea.plugins.path=" + run.resolve("plugins"),
                "-Didea.log.path=" + run, "-Djava.io.tmpdir=" + run, "-Xmx768m", "-cp", String.join(File.pathSeparator, jar.toString(),
                        jar.getParent().resolve("lib") + File.separator + "*", sdk.resolve("lib") + File.separator + "*", sdk.resolve("lib/mpsant") + File.separator + "*"),
                MpsServerApplication.class.getName()));
        cmd.addAll(appArgs);

        final var builder = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(run.resolve("server.log").toFile());
        final Map<String, String> env = builder.environment();
        env.put("MPS_SERVER_DATABASE_URL", databaseUrl());
        env.put("MPS_SERVER_DATABASE_USER", user);
        env.put("MPS_SERVER_DATABASE_PASSWORD", password);
        env.put("MPS_SERVER_DOLT_DATABASE", database);
        env.put("MPS_SERVER_PLUGIN_DIRECTORY", pluginDirectory());
        final String mindmap = mindmapHome();
        if (!mindmap.isBlank()) {
            env.put("MINDMAP_HOME", mindmap);
        }
        return builder.start();
    }

    private static String pluginDirectory() throws IOException {
        final String configured = System.getenv().getOrDefault("MPS_TEST_PLUGIN_DIRECTORY", System.getenv().getOrDefault("MPS_SERVER_PLUGIN_DIRECTORY", ""));
        if (!configured.isBlank()) {
            return configured;
        }
        final Path built = Path.of("src/test/resources/plugin/mindmap/target").toAbsolutePath().normalize();
        if (Files.isDirectory(built)) {
            try (final var entries = Files.list(built)) {
                if (entries.anyMatch(path -> path.toString().endsWith(".jar"))) {
                    return built.toString();
                }
            }
        }
        return "";
    }

    private static String mindmapHome() {
        final String configured = System.getenv().getOrDefault("MPS_TEST_MINDMAP_HOME", System.getenv().getOrDefault("MINDMAP_HOME", ""));
        if (!configured.isBlank()) {
            return configured;
        }
        final Path built = Path.of("src/test/resources/plugin/mindmap/target/mps").toAbsolutePath().normalize();
        return Files.isRegularFile(built.resolve(".mps/modules.xml")) ? built.toString() : "";
    }

    private String databaseUrl() {
        final int query = rootUrl.indexOf('?');
        final String prefix = query == -1 ? rootUrl : rootUrl.substring(0, query);
        final String params = query == -1 ? "?sessionVariables=dolt_transaction_commit=0" : rootUrl.substring(query);
        return prefix.substring(0, prefix.lastIndexOf('/') + 1) + database + params;
    }

    private void executeAdmin(String sql) throws SQLException {
        try (final var connection = DriverManager.getConnection(rootUrl, user, password);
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
        } finally {
            executeAdmin("DROP DATABASE IF EXISTS " + database);
        }
    }
}
