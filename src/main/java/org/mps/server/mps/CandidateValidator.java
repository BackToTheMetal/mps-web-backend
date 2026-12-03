package org.mps.server.mps;

import static org.mps.server.mps.NodeCodec.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;

import jetbrains.mps.core.aspects.constraints.rules.kinds.CanBeRootContext;
import jetbrains.mps.smodel.constraints.ConstraintsCanBeFacade;
import org.jetbrains.mps.openapi.model.SNode;
import org.mps.server.model.Diagnostic;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.ModelInfo;
import org.springframework.stereotype.Component;

/**
 * Validates models and nodes in a {@link RepositoryRevision} against MPS language rules and provider constraints.
 */
@Component
public class CandidateValidator {
    private final MpsRuntime runtime;

    public CandidateValidator(MpsRuntime runtime) {
        this.runtime = runtime;
    }

    /**
     * Validates all models, imports, roots, and nodes in the revision, returning any collected diagnostics.
     */
    public List<Diagnostic> validate(RepositoryRevision revision) {
        final var issues = new ArrayList<Diagnostic>();
        final var providers = new TreeSet<String>();
        final var modelNames = new HashSet<List<String>>();
        for (final var entry : new TreeMap<>(revision.metadata()).entrySet()) {
            final var info = entry.getValue();
            if (!modelNames.add(List.of(info.module(), info.name()))) {
                issues.add(new Diagnostic(info.id(), null, "name", "Duplicate model name in module: " + info.name()));
            }
            final var model = revision.model(info.id());
            for (final String imported : info.imports()) {
                if (parseModelReference(imported).resolve(revision) == null) {
                    issues.add(new Diagnostic(info.id(), null, "imports", "Imported model cannot be resolved: " + imported));
                }
            }
            providers.addAll(info.languages().keySet());
            final var ids = new HashSet<String>();
            final var pending = new ArrayDeque<SNode>();
            model.getRootNodes().forEach(pending::add);
            while (!pending.isEmpty()) {
                final var node = pending.removeFirst();
                if (!ids.add(id(node))) {
                    issue(issues, info, node, null, "Duplicate node identity.");
                } else {
                    validateNode(info, node, issues);
                    node.getChildren().forEach(pending::add);
                }
            }
        }
        providers.forEach(provider -> runtime.provider(provider).validate(revision, issues::add));
        return List.copyOf(issues);
    }

    private void validateNode(ModelInfo model, SNode node, List<Diagnostic> issues) {
        final var concept = node.getConcept();
        if (!concept.isValid() || concept.isAbstract() || !runtime.ownsConcept(model, concept)) {
            issue(issues, model, node, null, "Concept " + concept.getQualifiedName() + " is unavailable in this language release.");
            return;
        }
        final var parent = node.getParent();
        if (parent == null) {
            if (!concept.isRootable() || !ConstraintsCanBeFacade.checkCanBeRoot(new CanBeRootContext(concept, node.getModel())).isEmpty()) {
                issue(issues, model, node, null, "The language does not allow this concept as a root.");
            }
        } else {
            final var link = node.getContainmentLink();
            if (!parent.getConcept().getContainmentLinks().contains(link) || !NodeEditing.validChild(parent, node, link, concept)) {
                issue(issues, model, node, link.getName(), "The language rejected the node's containment.");
            }
        }
        checkProperties(model, node, issues);
        checkReferences(model, node, issues);
        for (final var link : concept.getContainmentLinks()) {
            if (!link.isOptional() && !node.getChildren(link).iterator().hasNext()) {
                issue(issues, model, node, link.getName(), "Required child is missing for " + link.getName() + ".");
            }
        }
    }

    private static void checkProperties(ModelInfo model, SNode node, List<Diagnostic> issues) {
        for (final var property : node.getProperties()) {
            if (!node.getConcept().getProperties().contains(property)) {
                issue(issues, model, node, property.getName(), "Property does not belong to this concept.");
                continue;
            }
            try {
                NodeEditing.validateValue(node, property, node.getProperty(property));
            } catch (InvalidInputException rejection) {
                issue(issues, model, node, property.getName(), rejection.getMessage());
            }
        }
    }

    private static void checkReferences(ModelInfo model, SNode node, List<Diagnostic> issues) {
        for (final var reference : node.getReferences()) {
            final var link = reference.getLink();
            final var target = reference.getTargetNode();
            if (!node.getConcept().getReferenceLinks().contains(link)) {
                issue(issues, model, node, link.getName(), "Reference does not belong to this concept.");
            } else if (target == null) {
                issue(issues, model, node, link.getName(), "Reference " + link.getName() + " could not be resolved.");
            } else if (!target.getConcept().isSubConceptOf(link.getTargetConcept()) || !NodeEditing.scope(node, link).contains(target)) {
                issue(issues, model, node, link.getName(), "Target is outside the scope of " + link.getName() + ".");
            }
        }
        for (final var link : node.getConcept().getReferenceLinks()) {
            if (!link.isOptional() && node.getReference(link) == null) {
                issue(issues, model, node, link.getName(), "Required reference is missing for " + link.getName() + ".");
            }
        }
    }

    private static void issue(List<Diagnostic> issues, ModelInfo model, SNode node, String feature, String message) {
        issues.add(new Diagnostic(model.id(), id(node), feature, message));
    }
}
