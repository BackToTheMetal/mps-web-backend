package org.mps.server.mps;

import static org.mps.server.mps.NodeCodec.*;

import java.util.Objects;

import jetbrains.mps.smodel.language.ConceptRegistry;
import jetbrains.mps.smodel.runtime.base.BasePropertyConstraintsDescriptor;
import org.jetbrains.mps.openapi.language.SProperty;
import org.jetbrains.mps.openapi.model.SNode;
import org.mps.server.model.AstRoot;
import org.mps.server.model.EditCommand;
import org.mps.server.model.EditKind;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.RootSummary;
import org.mps.server.rest.dto.RootDto;

/**
 * Operations for loading, querying, mutating, and capturing AST roots within an MPS {@link MemoryModel}.
 */
public final class ModelTree {
    private ModelTree() {
    }

    public static SNode require(MemoryModel model, String id) {
        final SNode node = model.getNode(parseId(id));
        if (node == null) {
            throw new InvalidInputException("Node " + id + " was not found in the draft.");
        }
        return node;
    }

    public static AstRoot capture(SNode root) {
        return new AstRoot(folder(root), encode(root));
    }

    public static RootDto captureDto(SNode root) {
        return new RootDto(folder(root), encodeDto(root));
    }

    public static String folder(SNode root) {
        final String virtualPackage = root.getProperty(PACKAGE);
        return virtualPackage == null ? "" : virtualPackage.replace('.', '/');
    }

    public static void setFolder(SNode root, String folder) {
        root.setProperty(PACKAGE, folder == null || folder.isEmpty() ? null : folder.replace('/', '.'));
    }

    public static boolean hasDefaultPropertyAccess(SNode node, SProperty property) {
        final var descriptor = ConceptRegistry.getInstance().getConstraintsDescriptor(node.getConcept()).getProperty(property);
        return descriptor instanceof BasePropertyConstraintsDescriptor standard && standard.isGetterDefault() && standard.isSetterDefault() && standard.isValidatorDefault();
    }

    public static RootSummary summary(SNode root) {
        return new RootSummary(id(root), folder(root), label(root), root.getConcept().getName());
    }

    public static void load(MemoryModel model, AstRoot root) {
        final SNode node = instantiate(model, root.tree());
        setFolder(node, root.folder());
        model.addRootNode(node);
    }

    /**
     * Applies a normalized {@link EditCommand} to {@code model} and returns {@code true} if the model changed.
     */
    public static boolean apply(MemoryModel model, EditCommand edit) {
        if (edit.kind() == EditKind.ADD) {
            if (edit.parent() == null) {
                load(model, new AstRoot(edit.folder(), edit.tree()));
            } else {
                insert(model, edit, instantiate(model, edit.tree()));
            }
            return true;
        }
        final SNode node = require(model, edit.node());
        switch (edit.kind()) {
            case REMOVE -> remove(model, node);
            case MOVE -> {
                final String oldFolder = node.getParent() == null ? folder(node) : "";
                remove(model, node);
                if (edit.parent() == null) {
                    setFolder(node, edit.folder() == null ? oldFolder : edit.folder());
                    model.addRootNode(node);
                } else {
                    if (!oldFolder.isEmpty()) {
                        node.setProperty(PACKAGE, null);
                    }
                    insert(model, edit, node);
                }
            }
            case PROPERTY -> {
                final var property = property(edit.feature());
                if (Objects.equals(node.getProperty(property), edit.value())) {
                    return false;
                }
                node.setProperty(property, edit.value());
            }
            case REFERENCE -> {
                final var link = reference(edit.feature());
                if (Objects.equals(target(node.getReference(link), model), edit.target())) {
                    return false;
                }
                setTarget(node, link, edit.target());
            }
            case FOLDER -> {
                if (folder(node).equals(edit.folder())) {
                    return false;
                }
                setFolder(node, edit.folder());
            }
            case ADD, INSTANTIATE_TEMPLATE, CREATE_CHILD, CREATE_ROOT ->
                    throw new InvalidInputException("Unknown edit " + edit.kind().wire());
        }
        return true;
    }

    public static void remove(MemoryModel model, SNode node) {
        if (node.getParent() == null) {
            model.removeRootNode(node);
        } else {
            node.getParent().removeChild(node);
        }
    }

    private static void insert(MemoryModel model, EditCommand edit, SNode node) {
        final SNode parent = require(model, edit.parent());
        final SNode before = edit.before() == null ? null : require(model, edit.before());
        if (before != null && before.getParent() != parent) {
            throw new InvalidInputException("Insertion anchor belongs to another parent.");
        }
        parent.insertChildBefore(role(edit.feature()), node, before);
    }
}
