package org.mps.server.plugins;

import static org.mps.server.mps.NodeCodec.*;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.jetbrains.mps.openapi.model.SModel;
import org.mps.server.config.ServerProperties;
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
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnExpression("!'${mps.server.agreement-home:}'.isBlank()")
public final class AgreementProvider implements LanguageProvider {
    public static final String ID = "agreement";
    private static final String AGREEMENT = "jetbrains.mps.samples.agreementLanguage";
    private static final String FORMULA = "jetbrains.mps.samples.formulaLanguage";

    private final Path project;
    private final Map<String, AstNode> templates = new HashMap<>();

    public AgreementProvider(ServerProperties properties) {
        this.project = Path.of(properties.agreementHome());
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Path project() {
        return project;
    }

    @Override
    public Set<String> languages() {
        return Set.of(AGREEMENT, FORMULA);
    }

    @Override
    public List<String> importedModels() {
        return List.of(AGREEMENT + ".declarations");
    }

    @Override
    public void initialize(Function<String, SModel> models) {
        for (final var root : models.apply("postingrules.agreement").getRootNodes()) {
            templates.put(label(root), encode(root));
        }
        if (!templates.keySet().containsAll(List.of("Regular", "LowPay"))) {
            throw new IllegalStateException("The compiled Agreement project must contain Regular and LowPay plans.");
        }
    }

    @Override
    public AstNode template(MemoryModel model, String template, String name) {
        final AstNode source = templates.get(template);
        if (source == null) {
            throw new InvalidInputException("Choose the Regular or LowPay Plan template.");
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
        final List<String> folders = List.of("Residential/Standard", "Residential/Low income", "Commercial", "Pilot programs");
        for (int i = 0; i < folders.size(); i++) {
            final String template = i % 2 == 0 ? "Regular" : "LowPay";
            final var tree = template(model, template, i < 2 ? template : template + " " + (i + 1));
            ModelTree.load(model, new AstRoot(folders.get(i), tree));
        }
    }

    private static void issueIds(MemoryModel model, AstNode source, Map<String, String> ids) {
        ids.put(source.id(), org.mps.server.mps.NodeCodec.id(model.createNode(concept(source.concept()))));
        for (final var child : source.children()) {
            issueIds(model, child.node(), ids);
        }
    }

    private static AstNode remap(AstNode node, Map<String, String> ids) {
        final List<Association> references = node.references().stream().map(ref -> {
            TargetRef target = ref.target();
            if (target != null && target.model() == null && ids.containsKey(target.node())) {
                target = new TargetRef(null, ids.get(target.node()), target.hint());
            }
            return new Association(ref.feature(), target);
        }).toList();
        final List<ChildNode> children = node.children().stream().map(child -> new ChildNode(child.role(), remap(child.node(), ids))).toList();
        return new AstNode(ids.get(node.id()), node.concept(), node.properties(), references, children);
    }
}
