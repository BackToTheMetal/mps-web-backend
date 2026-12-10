package org.mps.server.mps;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mps.server.mps.NodeCodec.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.jetbrains.mps.openapi.language.SConcept;
import org.jetbrains.mps.openapi.language.SContainmentLink;
import org.jetbrains.mps.openapi.language.SProperty;
import org.jetbrains.mps.openapi.model.SNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mps.server.config.ServerProperties;
import org.mps.server.model.AstRoot;
import org.mps.server.model.ModelInfo;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Verifies {@link MpsRuntime} and {@link LanguageUpgrades} executing the compiled native MPS migration in MindMap v2.
 */
public class LanguageUpgradesMindMapIT {
    private static final String LANGUAGE = "jetbrains.mps.samples.mindmaps";

    @Test
    void executesNativeMigrationFromV1ToV2OnMindMapModelOnly(@TempDir Path tempDir) throws Exception {
        final String mpsHome = System.getenv().getOrDefault("MPS_HOME", System.getProperty("idea.home.path", ""));
        assumeTrue(!mpsHome.isBlank() && (Files.isRegularFile(Path.of(mpsHome, "product-info.json"))
                || Files.isRegularFile(Path.of(mpsHome, "Resources/product-info.json"))),
                "Set MPS_HOME to JetBrains MPS 2026.1.2 to run embedded MPS migration tests.");

        final Path v2PluginDir = Path.of("src/test/resources/plugin/mindmap/v2/target").toAbsolutePath().normalize();
        final Path v2MpsHome = v2PluginDir.resolve("mps");
        assumeTrue(Files.isRegularFile(v2MpsHome.resolve(".mps/modules.xml")),
                "Compile mindmap v2 MPS project before running this test.");

        final Path sdk = Path.of(mpsHome).toAbsolutePath().normalize();
        final Path macJava = sdk.resolve("jbr/Contents/Home/bin/java");
        final Path flatJava = sdk.resolve(System.getProperty("os.name").startsWith("Windows") ? "jbr/bin/java.exe" : "jbr/bin/java");
        final String java = (Files.isRegularFile(macJava) ? macJava : flatJava).toString();
        final String classpath = String.join(File.pathSeparator,
                System.getProperty("java.class.path"),
                sdk.resolve("lib") + File.separator + "*",
                sdk.resolve("lib/mpsant") + File.separator + "*");
        final Path log = tempDir.resolve("it-mps.log");
        final Process process = new ProcessBuilder(
                java,
                "--enable-native-access=ALL-UNNAMED",
                "-ea",
                "-Djava.awt.headless=true",
                "-Didea.home.path=" + sdk,
                "-Dmps.mindmap.home=" + v2MpsHome,
                "-Didea.system.path=" + tempDir.resolve("system"),
                "-Didea.config.path=" + tempDir.resolve("config"),
                "-Didea.plugins.path=" + tempDir.resolve("plugins"),
                "-Didea.log.path=" + tempDir.resolve("log"),
                "-Xmx768m",
                "-cp", classpath,
                LanguageUpgradesMindMapIT.class.getName(),
                v2PluginDir.toString())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        final boolean finished = process.waitFor(120, TimeUnit.SECONDS);
        final String output = Files.exists(log) ? Files.readString(log) : "";
        if (!finished) {
            process.destroyForcibly();
            fail("Embedded MPS migration process timed out.\n" + output);
        }
        assertEquals(0, process.exitValue(), "Embedded MPS migration failed:\n" + output);
    }

    public static void main(String[] args) throws Exception {
        final Path v2PluginDir = Path.of(args[0]).toAbsolutePath().normalize();
        try (var runtime = new MpsRuntime(
                new ServerProperties("jdbc:mysql://127.0.0.1:3307/mps_web_backend", "root", "", "mps_web_backend",
                        4, 5000, 1024, v2PluginDir.toString(), "", "", "", ""),
                emptyProviders())) {
            final var validator = new CandidateValidator(runtime);
            final var upgrades = new LanguageUpgrades(runtime, validator);

            // Both release 0 (v1) and release 1 (v2) are registered by mindmap v2
            assertEquals(1, runtime.currentVersion("mindmap"));
            assertEquals("0", runtime.version("mindmap", 0).dependencies().get(LANGUAGE));
            assertEquals("1", runtime.version("mindmap", 1).dependencies().get(LANGUAGE));

            final ModelInfo v1Model = runtime.read(() -> runtime.newModel("demo", "migration.main", "main", Map.of("mindmap", 0), List.of()));
            final ModelInfo plainModel = runtime.read(() -> runtime.newModel("demo", "plain.notes", "main", Map.of(), List.of()));
            final Map<String, ModelInfo> models = Map.of(v1Model.id(), v1Model, plainModel.id(), plainModel);

            final LanguageUpgrades.Candidate candidate = runtime.write(() -> {
                try (var revision = runtime.restore(models, Map.of())) {
                    final MemoryModel mm = revision.model(v1Model.id());
                    final SConcept mindMapConcept = conceptByName(runtime, v1Model, "MindMap");
                    final SConcept thoughtConcept = conceptByName(runtime, v1Model, "Thought");
                    final SConcept coreConcept = conceptByName(runtime, v1Model, "CoreThrought");
                    final SContainmentLink thoughtsLink = linkByName(mindMapConcept, "thoughts");
                    final SProperty clickedProp = propByName(thoughtConcept, "myIsClicked");

                    final SNode root = mm.createNode(mindMapConcept);
                    root.setProperty(NAME, "Migration Demo");
                    ModelTree.setFolder(root, "Migrations/Demo");
                    mm.addRootNode(root);

                    final SNode regularThought = mm.createNode(thoughtConcept);
                    regularThought.setProperty(NAME, "Standard Topic");
                    root.addChild(thoughtsLink, regularThought);

                    final SNode clickedThought = mm.createNode(thoughtConcept);
                    clickedThought.setProperty(NAME, "Selected Topic");
                    clickedThought.setProperty(clickedProp, "true");
                    root.addChild(thoughtsLink, clickedThought);

                    final SNode coreThought = mm.createNode(coreConcept);
                    coreThought.setProperty(NAME, "Core Topic");
                    root.addChild(thoughtsLink, coreThought);

                    return upgrades.upgrade(revision, "mindmap", 1);
                }
            });

            assertEquals(List.of(v1Model.id()), candidate.affectedModels());
            assertEquals(List.of(new LanguageUpgrades.Step("mindmap", 0, 1)), candidate.steps());
            assertEquals(1, candidate.models().get(v1Model.id()).languages().get("mindmap").version());
            assertTrue(candidate.models().get(plainModel.id()).languages().isEmpty());

            final AstRoot migratedRoot = candidate.roots().values().iterator().next().root();
            assertEquals("Migrations/Demo", migratedRoot.folder());
            assertEquals("Migrated from v1", propertyValue(migratedRoot.tree(), "summary"));

            final var children = migratedRoot.tree().children().stream().map(c -> c.node()).toList();
            assertEquals(3, children.size());
            assertEquals("normal", propertyValue(children.get(0), "priority"));
            assertEquals("high", propertyValue(children.get(1), "priority"));
            assertEquals("high", propertyValue(children.get(2), "priority"));
        }
    }

    private static SConcept conceptByName(MpsRuntime runtime, ModelInfo model, String name) {
        return runtime.concepts(model).stream()
                .filter(c -> name.equals(c.getName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing concept " + name));
    }

    private static SContainmentLink linkByName(SConcept concept, String name) {
        for (final SContainmentLink link : concept.getContainmentLinks()) {
            if (name.equals(link.getName())) {
                return link;
            }
        }
        throw new AssertionError("Missing containment link " + name);
    }

    private static SProperty propByName(SConcept concept, String name) {
        for (final SProperty prop : concept.getProperties()) {
            if (name.equals(prop.getName())) {
                return prop;
            }
        }
        throw new AssertionError("Missing property " + name);
    }

    private static String propertyValue(org.mps.server.model.AstNode node, String name) {
        return node.properties().stream()
                .filter(p -> name.equals(p.feature().name()))
                .map(p -> p.value())
                .findFirst()
                .orElse(null);
    }

    private static ObjectProvider<LanguageProvider> emptyProviders() {
        return new ObjectProvider<>() {
            @Override
            public LanguageProvider getObject() {
                return null;
            }

            @Override
            public LanguageProvider getObject(Object... args) {
                return null;
            }

            @Override
            public LanguageProvider getIfAvailable() {
                return null;
            }

            @Override
            public LanguageProvider getIfUnique() {
                return null;
            }

            @Override
            public Stream<LanguageProvider> stream() {
                return Stream.empty();
            }
        };
    }
}
