package org.mps.server.mps;

import static org.mps.server.mps.NodeCodec.*;
import static org.mps.server.model.ValidationSupport.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import jetbrains.mps.core.aspects.constraints.rules.kinds.CanBeAncestorContext;
import jetbrains.mps.core.aspects.constraints.rules.kinds.CanBeRootContext;
import jetbrains.mps.core.aspects.constraints.rules.kinds.ContainmentContext;
import jetbrains.mps.scope.Scope;
import jetbrains.mps.smodel.constraints.ConstraintsCanBeFacade;
import jetbrains.mps.smodel.constraints.ModelConstraints;
import jetbrains.mps.smodel.language.ConceptRegistry;
import org.jetbrains.mps.openapi.language.SConcept;
import org.jetbrains.mps.openapi.language.SContainmentLink;
import org.jetbrains.mps.openapi.language.SProperty;
import org.jetbrains.mps.openapi.language.SReferenceLink;
import org.jetbrains.mps.openapi.language.SType;
import org.jetbrains.mps.openapi.model.SNode;
import org.mps.server.model.AstNode;
import org.mps.server.model.EditCommand;
import org.mps.server.model.Feature;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.PropertyValue;
import org.mps.server.model.TargetRef;
import org.mps.server.rest.dto.ContainmentDto;
import org.mps.server.rest.dto.NodeDetailsDto;
import org.mps.server.rest.dto.PropertyFieldDto;
import org.mps.server.rest.dto.ReferenceFieldDto;
import org.mps.server.rest.dto.TargetChoiceDto;
import org.mps.server.rest.dto.TargetDto;
import org.springframework.stereotype.Component;

/**
 * Normalizes, validates, and builds inspector/target metadata for edits on MPS models.
 */
@Component
public class NodeEditing {
    private final MpsRuntime runtime;

    public NodeEditing(MpsRuntime runtime) {
        this.runtime = runtime;
    }

    public boolean rootLocal(SNode node, EditCommand edit) {
        if ("folder".equals(edit.kind())) {
            return node.getParent() == null && ModelTree.hasDefaultPropertyAccess(node, PACKAGE);
        }
        final SProperty property = findProperty(node.getConcept(), edit.feature());
        return (node.getParent() != null || !PACKAGE.equals(property)) && ModelTree.hasDefaultPropertyAccess(node, property);
    }

    /**
     * Expands template or node-creation commands into canonical {@link EditCommand} operations.
     */
    public EditCommand normalize(MemoryModel model, ModelInfo info, EditCommand edit) {
        if (edit == null || edit.kind() == null) {
            throw new InvalidInputException("Each edit requires a kind.");
        }
        return switch (edit.kind()) {
            case "copyPlan", "instantiateTemplate" -> {
                final String providerId = edit.feature() != null && !edit.feature().id().isBlank() ? edit.feature().id()
                        : info.languages().keySet().stream().findFirst().orElse(null);
                if (providerId == null || !info.languages().containsKey(providerId)) {
                    throw new InvalidInputException("Install a template-capable language provider on this model.");
                }
                final AstNode tree = runtime.provider(providerId).template(model, edit.node(), requiredText(edit.value(), "Root name", 200));
                yield EditCommand.add(null, null, null, tree, validFolder(edit.folder()));
            }
            case "createChild" -> {
                final var type = knownConcept(info, edit.tree() == null ? null : edit.tree().concept());
                final var tree = new AstNode(id(model.createNode(type)), feature(type), List.of(), List.of(), List.of());
                yield EditCommand.add(requiredText(edit.parent(), "Parent node", 400), edit.feature(), edit.before(), tree, null);
            }
            case "createRoot" -> {
                final var type = knownConcept(info, edit.tree() == null ? null : edit.tree().concept());
                final var properties = edit.value() != null && type.getProperties().contains(NAME)
                        ? List.of(new PropertyValue(feature(NAME), requiredText(edit.value(), "Root name", 200))) : List.<PropertyValue>of();
                final var tree = new AstNode(id(model.createNode(type)), feature(type), properties, List.of(), List.of());
                yield EditCommand.add(null, null, null, tree, validFolder(edit.folder()));
            }
            case "add" -> {
                if (edit.tree() == null) {
                    throw new InvalidInputException("Add requires a subtree.");
                }
                yield EditCommand.add(edit.parent(), edit.feature(), edit.before(), edit.tree(), edit.parent() == null ? validFolder(edit.folder()) : null);
            }
            case "folder" -> EditCommand.folder(edit.node(), validFolder(edit.folder()));
            case "move" -> new EditCommand(edit.kind(), edit.node(), edit.parent(), edit.feature(), edit.before(), null, null, null,
                    edit.parent() == null && edit.folder() != null ? validFolder(edit.folder()) : null);
            case "property", "reference", "remove" -> edit;
            default -> throw new InvalidInputException("Unknown edit " + edit.kind());
        };
    }

    /**
     * Validates a normalized {@link EditCommand} against MPS concept, containment, property, and scope constraints.
     */
    public void validate(MemoryModel model, ModelInfo info, EditCommand edit) {
        final SNode node = "add".equals(edit.kind()) ? null : ModelTree.require(model, edit.node());
        switch (edit.kind()) {
            case "add", "move" -> {
                final SNode parent = edit.parent() == null ? null : ModelTree.require(model, edit.parent());
                final SConcept concept = node == null ? knownConcept(info, edit.tree().concept()) : node.getConcept();
                if (parent == null) {
                    if (edit.feature() != null || edit.before() != null) {
                        throw new InvalidInputException("Roots are placed by folder.");
                    }
                    if (!ConstraintsCanBeFacade.checkCanBeRoot(new CanBeRootContext(concept, model)).isEmpty()) {
                        throw new InvalidInputException(concept.getName() + " cannot be a root in this model.");
                    }
                } else {
                    final SContainmentLink role = findRole(parent.getConcept(), edit.feature());
                    for (var ancestor = parent; ancestor != null; ancestor = ancestor.getParent()) {
                        if (ancestor == node) {
                            throw new InvalidInputException("A node cannot contain itself.");
                        }
                    }
                    if (edit.before() != null) {
                        final SNode anchor = ModelTree.require(model, edit.before());
                        if (anchor == node || anchor.getParent() != parent) {
                            throw new InvalidInputException("Invalid insertion anchor.");
                        }
                    }
                    if (!validChild(parent, node, role, concept)) {
                        throw new InvalidInputException(concept.getName() + " is invalid in " + role.getName() + ".");
                    }
                }
                if (edit.tree() != null) {
                    validateShape(info, edit.tree());
                }
            }
            case "property" -> {
                final SProperty property = findProperty(node.getConcept(), edit.feature());
                if (node.getParent() == null && PACKAGE.equals(property)) {
                    throw new InvalidInputException("Use the folder edit for a root.");
                }
                validateValue(node, property, edit.value());
            }
            case "reference" -> {
                final SReferenceLink feature = findReference(node.getConcept(), edit.feature());
                if (edit.target() != null) {
                    final SNode target = resolve(model, edit.target());
                    if (target != null && (!target.getConcept().isSubConceptOf(feature.getTargetConcept()) || !scope(node, feature).contains(target))) {
                        throw new InvalidInputException("The target is outside the scope of " + feature.getName() + ".");
                    }
                }
            }
            case "folder" -> {
                if (node.getParent() != null) {
                    throw new InvalidInputException("Only roots can be moved to folders.");
                }
            }
            case "remove" -> {
            }
            default -> throw new InvalidInputException("Unknown edit " + edit.kind());
        }
    }

    private void validateShape(ModelInfo info, AstNode tree) {
        final var concept = knownConcept(info, tree.concept());
        final var seenProperties = new HashSet<String>();
        for (final var property : tree.properties()) {
            final var field = findProperty(concept, property.feature());
            if (!seenProperties.add(property.feature().id())) {
                throw new InvalidInputException("Duplicate property " + field.getName());
            }
            validateValue(null, field, property.value());
        }
        final var seenReferences = new HashSet<String>();
        for (final var association : tree.references()) {
            final var link = findReference(concept, association.feature());
            if (!seenReferences.add(association.feature().id())) {
                throw new InvalidInputException("Duplicate reference " + link.getName());
            }
        }
        final var singleRoles = new HashSet<String>();
        for (final var child : tree.children()) {
            final var link = findRole(concept, child.role());
            if (!knownConcept(info, child.node().concept()).isSubConceptOf(link.getTargetConcept()) || (!link.isMultiple() && !singleRoles.add(child.role().id()))) {
                throw new InvalidInputException("Invalid contents for " + link.getName());
            }
            validateShape(info, child.node());
        }
    }

    /**
     * Builds editable property, reference, and valid-child metadata for node {@code id}.
     */
    public NodeDetailsDto details(MemoryModel model, ModelInfo info, String id) {
        final SNode node = ModelTree.require(model, id);
        final var concept = node.getConcept();
        final var properties = concept.getProperties().stream().filter(p -> node.getParent() != null || !PACKAGE.equals(p)).sorted(Comparator.comparing(SProperty::getName))
                .map(p -> new PropertyFieldDto(featureDto(p)).value(node.getProperty(p))).toList();
        final var references = concept.getReferenceLinks().stream().sorted(Comparator.comparing(SReferenceLink::getName)).map(link -> {
                    final var reference = node.getReference(link);
                    final TargetRef target = target(reference, model);
                    final SNode resolved = target != null && target.node() == null ? reference.getTargetNode() : resolve(model, target);
                    final TargetDto dtoTarget = target == null ? null : new TargetDto().model(target.model()).node(target.node()).hint(target.hint());
                    return new ReferenceFieldDto(featureDto(link), resolved != null).target(dtoTarget).label(resolved == null ? null : label(resolved));
                }).toList();
        final var availableConcepts = runtime.concepts(info);
        final List<ContainmentDto> roles = new ArrayList<>();
        for (final var role : concept.getContainmentLinks()) {
            final var candidates = availableConcepts.stream().filter(child -> validChild(node, null, role, child)).map(NodeCodec::featureDto).toList();
            if (!candidates.isEmpty()) {
                roles.add(new ContainmentDto(featureDto(role), candidates));
            }
        }
        roles.sort(Comparator.comparing(role -> role.getRole().getName()));
        return new NodeDetailsDto(id, label(node), featureDto(concept), properties, references, roles);
    }

    /**
     * Resolves and filters in-scope target candidates for reference {@code featureId} on node {@code id}.
     */
    public List<TargetChoiceDto> targets(MemoryModel model, String id, String featureId, String query) {
        final SNode node = ModelTree.require(model, id);
        final var link = findReference(node.getConcept(), new Feature(featureId, ""));
        final var result = new ArrayList<TargetChoiceDto>();
        final String search = query == null ? "" : query.toLowerCase(Locale.ROOT);
        for (final SNode target : scope(node, link).getAvailableElements("")) {
            if (target == null || !target.getConcept().isSubConceptOf(link.getTargetConcept())) {
                continue;
            }
            final String label = label(target);
            if (!label.toLowerCase(Locale.ROOT).contains(search)) {
                continue;
            }
            final String modelRef = target.getModel() == model ? null : persistence().asString(target.getModel().getReference());
            result.add(new TargetChoiceDto(new TargetDto().model(modelRef).node(id(target)).hint(label), label, target.getConcept().getName()));
        }
        return result.stream().distinct().sorted(Comparator.comparing(TargetChoiceDto::getLabel).thenComparing(t -> t.getTarget().getNode())).limit(250).toList();
    }

    static Scope scope(SNode node, SReferenceLink link) {
        return ModelConstraints.getReferenceDescriptor(node, link).getScope();
    }

    static boolean validChild(SNode parent, SNode child, SContainmentLink role, SConcept concept) {
        if (!concept.isSubConceptOf(role.getTargetConcept())) {
            return false;
        }
        if (!role.isMultiple()) {
            for (final SNode existing : parent.getChildren(role)) {
                if (existing != child) {
                    return false;
                }
            }
        }
        final var context = new ContainmentContext.Builder().parentNode(parent).childNode(child).childConcept(concept).link(role).build();
        if (!ConstraintsCanBeFacade.checkCanBeParent(context).isEmpty() || !ConstraintsCanBeFacade.checkCanBeChild(context).isEmpty()) {
            return false;
        }
        for (var ancestor = parent; ancestor != null; ancestor = ancestor.getParent()) {
            final var ancestorContext = new CanBeAncestorContext.Builder().ancestorNode(ancestor).parentNode(parent).descendantNode(child).childConcept(concept).link(role).build();
            if (!ConstraintsCanBeFacade.checkCanBeAncestor(ancestorContext).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private SConcept knownConcept(ModelInfo model, Feature feature) {
        if (feature == null) {
            throw new InvalidInputException("A concept is required.");
        }
        final var concept = concept(feature);
        if (!concept.isValid() || concept.isAbstract() || !runtime.ownsConcept(model, concept)) {
            throw new InvalidInputException("Concept is unavailable in the selected model: " + feature.name());
        }
        return concept;
    }

    private static SContainmentLink findRole(SConcept concept, Feature feature) {
        return concept.getContainmentLinks().stream().filter(role -> hasId(feature, feature(role))).findFirst()
                .orElseThrow(() -> new InvalidInputException("Containment role is not present on " + concept.getName() + "."));
    }

    private static SProperty findProperty(SConcept concept, Feature field) {
        return concept.getProperties().stream().filter(p -> hasId(field, feature(p))).findFirst()
                .orElseThrow(() -> new InvalidInputException("Property is not present on " + concept.getName() + "."));
    }

    private static SReferenceLink findReference(SConcept concept, Feature field) {
        return concept.getReferenceLinks().stream().filter(r -> hasId(field, feature(r))).findFirst()
                .orElseThrow(() -> new InvalidInputException("Reference is not present on " + concept.getName() + "."));
    }

    private static boolean hasId(Feature want, Feature actual) {
        return want != null && Objects.equals(want.id(), actual.id());
    }

    static void validateValue(SNode node, SProperty property, String value) {
        if (value == null) {
            return;
        }
        if (value.indexOf('\0') >= 0) {
            throw new InvalidInputException("A property cannot contain NUL.");
        }
        final Object typed = property.getType().fromString(value);
        if (typed == SType.NOT_A_VALUE) {
            throw new InvalidInputException("Invalid value for " + property.getName() + ".");
        }
        if (node != null && !ConceptRegistry.getInstance().getConstraintsDescriptor(node.getConcept()).getProperty(property).validateValue(node, typed, ignored -> {
        })) {
            throw new InvalidInputException("The language rejected the value for " + property.getName() + ".");
        }
    }
}
