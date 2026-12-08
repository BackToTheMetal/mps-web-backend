package org.mps.plugins.mindmap;

import static org.mps.server.mps.NodeCodec.*;

import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.jetbrains.mps.openapi.model.SModel;
import org.mps.server.model.Association;
import org.mps.server.model.AstNode;
import org.mps.server.model.AstRoot;
import org.mps.server.model.ChildNode;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.PropertyValue;
import org.mps.server.model.TargetRef;
import org.mps.server.mps.LanguageProvider;
import org.mps.server.mps.MemoryModel;
import org.mps.server.mps.ModelTree;

/**
 * Test {@link LanguageProvider} plugin backed by the bundled JetBrains MPS MindMap sample language.
 */
public class MindMapPlugin implements LanguageProvider {
    public static final String ID = "mindmap";
    private static final String LANGUAGE = "jetbrains.mps.samples.mindmaps";
    private static final String SANDBOX_MODEL = "jetbrains.mps.samples.mindmaps.sandbox.model";
    private static final String DEFAULT_TEMPLATE = "JetBrains Products";

    private final Path project;
    private final Map<String, AstNode> templates = new HashMap<>();

    public MindMapPlugin() {
        this.project = resolveProject();
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Set<String> languages() {
        return Set.of(LANGUAGE);
    }

    @Override
    public Map<Integer, Map<String, String>> releases() {
        return Map.of(
                0, Map.of(LANGUAGE, "0"),
                1, Map.of(LANGUAGE, "1"));
    }

    @Override
    public Path project() {
        return project;
    }

    @Override
    public Map<String, String> mpsPlugins() {
        return Map.of("jetpad", "jetbrains.jetpad", "mps-diagram-editor", "jetbrains.mps.editor.diagram");
    }

    @Override
    public void initialize(Function<String, SModel> models) {
        for (final var root : models.apply(SANDBOX_MODEL).getRootNodes()) {
            templates.put(label(root), encode(root));
        }
        if (!templates.containsKey(DEFAULT_TEMPLATE)) {
            throw new IllegalStateException("The compiled MindMap project must contain the '" + DEFAULT_TEMPLATE + "' root.");
        }
    }

    @Override
    public AstNode template(MemoryModel model, String template, String name) {
        final String key = template == null || template.isBlank() ? DEFAULT_TEMPLATE : template;
        final AstNode source = templates.get(key);
        if (source == null) {
            throw new InvalidInputException("Unknown MindMap template: " + key);
        }
        final var ids = new HashMap<String, String>();
        issueIds(model, source, ids);
        final AstNode copy = remap(source, ids);
        final var properties = new ArrayList<>(copy.properties());
        properties.removeIf(property -> property.feature().equals(feature(NAME)));
        properties.add(new PropertyValue(feature(NAME), name));
        return new AstNode(copy.id(), copy.concept(), properties, copy.references(), copy.children());
    }

    @Override
    public void seedSampleRoots(MemoryModel model) {
        final List<Map.Entry<String, String>> entries = List.of(
                Map.entry("Product Maps", "JetBrains Products"),
                Map.entry("Product Maps", "Platform Overview"),
                Map.entry("Sandboxes", "Architecture Map"),
                Map.entry("Archive", "Legacy Topics"));
        for (final var entry : entries) {
            final var tree = template(model, DEFAULT_TEMPLATE, entry.getValue());
            ModelTree.load(model, new AstRoot(entry.getKey(), tree));
        }
    }

    private static Path resolveProject() {
        final String property = System.getProperty("mps.mindmap.home", "");
        if (!property.isBlank()) {
            return Path.of(property);
        }
        final String env = System.getenv().getOrDefault("MINDMAP_HOME", "");
        if (!env.isBlank()) {
            return Path.of(env);
        }
        final var candidates = new ArrayList<Path>();
        try {
            final Path location = Path.of(MindMapPlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            final Path dir = Files.isDirectory(location) ? location : location.getParent();
            candidates.add(dir.resolve("mps"));
            if (dir.getParent() != null) {
                candidates.add(dir.getParent().resolve("mps"));
            }
        } catch (URISyntaxException ignored) {
        }
        candidates.add(Path.of("src/test/resources/plugin/mindmap/v2/target/mps"));
        candidates.add(Path.of("src/test/resources/plugin/mindmap/v2/mps"));
        for (final Path candidate : candidates) {
            if (Files.isRegularFile(candidate.resolve(".mps/modules.xml"))) {
                return candidate.toAbsolutePath().normalize();
            }
        }
        return Path.of("src/test/resources/plugin/mindmap/v2/target/mps").toAbsolutePath().normalize();
    }

    private static void issueIds(MemoryModel model, AstNode source, Map<String, String> ids) {
        ids.put(source.id(), org.mps.server.mps.NodeCodec.id(model.createNode(concept(source.concept()))));
        for (final var child : source.children()) {
            issueIds(model, child.node(), ids);
        }
    }

    private static AstNode remap(AstNode node, Map<String, String> ids) {
        final List<Association> references = new ArrayList<>();
        for (final var ref : node.references()) {
            TargetRef target = ref.target();
            if (target != null && target.model() == null) {
                if (!ids.containsKey(target.node())) {
                    continue;
                }
                target = new TargetRef(null, ids.get(target.node()), target.hint());
            }
            references.add(new Association(ref.feature(), target));
        }
        final List<ChildNode> children = node.children().stream().map(child -> new ChildNode(child.role(), remap(child.node(), ids))).toList();
        return new AstNode(ids.get(node.id()), node.concept(), node.properties(), references, children);
    }
}
