package org.mps.server.mps;

import static org.mps.server.mps.NodeCodec.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.jetbrains.mps.openapi.language.SConcept;
import org.jetbrains.mps.openapi.language.SReferenceLink;
import org.jetbrains.mps.openapi.model.SNode;
import org.mps.server.model.LanguageVersion;
import org.mps.server.model.TargetRef;

/**
 * Execution context for a single language-migration step, tracking node identity remappings and cross-model moves.
 */
public final class MigrationContext {
    private record Address(
            String model,
            String node) {
    }

    private record LocalReference(
            SNode node,
            SReferenceLink link,
            TargetRef target) {
    }

    private final RepositoryRevision revision;
    private final LanguageVersion from;
    private final LanguageVersion to;
    private final Runnable nativeStep;
    private final Map<Address, Address> mappings = new HashMap<>();
    private boolean nativeRan;

    public MigrationContext(RepositoryRevision revision, LanguageVersion from, LanguageVersion to, Runnable nativeStep) {
        this.revision = revision;
        this.from = from;
        this.to = to;
        this.nativeStep = nativeStep;
    }

    public RepositoryRevision revision() {
        return revision;
    }

    public LanguageVersion from() {
        return from;
    }

    public LanguageVersion to() {
        return to;
    }

    public void runNative() {
        if (nativeRan) {
            throw new IllegalStateException("The native migration already ran for this step.");
        }
        nativeStep.run();
        nativeRan = true;
    }

    public void remap(String oldModelReference, String oldNode, SNode replacement) {
        final var oldAddress = new Address(oldModelReference, oldNode);
        final var newAddress = address(replacement);
        if (!oldAddress.equals(newAddress)) {
            mappings.put(oldAddress, newAddress);
        }
    }

    /**
     * Replaces {@code old} with a new node of {@code concept} at the same position and records its remapped identity.
     */
    public SNode replace(SNode old, SConcept concept, boolean preserveId, Consumer<SNode> populate) {
        final var model = (MemoryModel) old.getModel();
        final var parent = old.getParent();
        final var role = old.getContainmentLink();
        final var next = old.getNextSibling();
        final var original = address(old);
        final String folder = parent == null ? ModelTree.folder(old) : null;
        final var replacement = preserveId ? model.createNode(concept, old.getNodeId()) : model.createNode(concept);
        populate.accept(replacement);
        ModelTree.remove(model, old);
        if (parent == null) {
            ModelTree.setFolder(replacement, folder);
            model.addRootNode(replacement);
        } else {
            parent.insertChildBefore(role, replacement, next);
        }
        remap(original.model(), original.node(), replacement);
        return replacement;
    }

    /**
     * Moves a root node to {@code destination}, preserves local references across models, and records node identity remappings.
     */
    public void moveRoot(SNode root, MemoryModel destination) {
        if (root.getParent() != null) {
            throw new IllegalArgumentException("Move a root or remap a relocated child explicitly.");
        }
        final var original = (MemoryModel) root.getModel();
        final String reference = persistence().asString(original.getReference());
        final var nodes = descendants(root);
        final var localReferences = new ArrayList<LocalReference>();
        for (final SNode node : nodes) {
            if (destination.getNode(node.getNodeId()) != null) {
                throw new IllegalArgumentException("Destination already has node " + id(node));
            }
            for (final var link : node.getReferences()) {
                final var target = target(link, original);
                if (target.model() == null && target.node() != null) {
                    localReferences.add(new LocalReference(node, link.getLink(), new TargetRef(reference, target.node(), target.hint())));
                }
            }
        }
        original.removeRootNode(root);
        destination.addRootNode(root);
        localReferences.forEach(local -> setTarget(local.node(), local.link(), local.target()));
        for (final SNode node : nodes) {
            remap(reference, id(node), node);
        }
    }

    /**
     * Rewrites references across all models in the revision to point to remapped migration targets.
     */
    public void rewriteReferences() {
        if (mappings.isEmpty()) {
            return;
        }
        for (final var model : revision.models().values()) {
            final String reference = persistence().asString(model.getReference());
            for (final var root : model.getRootNodes()) {
                for (final var node : descendants(root)) {
                    for (final var link : node.getReferences()) {
                        final var target = target(link, model);
                        if (target.node() == null) {
                            continue;
                        }
                        final var source = new Address(target.model() == null ? reference : target.model(), target.node());
                        final var mapped = remapped(source);
                        if (!source.equals(mapped)) {
                            setTarget(node, link.getLink(), new TargetRef(reference.equals(mapped.model()) ? null : mapped.model(), mapped.node(), target.hint()));
                        }
                    }
                }
            }
        }
    }

    private Address remapped(Address source) {
        final var visited = new HashSet<Address>();
        Address current = source;
        while (mappings.containsKey(current)) {
            if (!visited.add(current)) {
                throw new IllegalArgumentException("Cyclic migration identity mapping.");
            }
            current = mappings.get(current);
        }
        return current;
    }

    private static Address address(SNode node) {
        return new Address(persistence().asString(node.getModel().getReference()), id(node));
    }

    private static List<SNode> descendants(SNode root) {
        final var nodes = new ArrayList<SNode>();
        final var queue = new ArrayDeque<SNode>();
        queue.add(root);
        while (!queue.isEmpty()) {
            final var node = queue.removeFirst();
            nodes.add(node);
            node.getChildren().forEach(queue::add);
        }
        return nodes;
    }
}
