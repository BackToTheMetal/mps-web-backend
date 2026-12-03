package org.mps.server.mps;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jetbrains.mps.smodel.DynamicReference;
import jetbrains.mps.smodel.SNodePointer;
import jetbrains.mps.smodel.SNodeUtil;
import jetbrains.mps.smodel.StaticReference;
import jetbrains.mps.smodel.adapter.ids.MetaIdHelper;
import jetbrains.mps.smodel.adapter.ids.SConceptId;
import jetbrains.mps.smodel.adapter.ids.SContainmentLinkId;
import jetbrains.mps.smodel.adapter.ids.SPropertyId;
import jetbrains.mps.smodel.adapter.ids.SReferenceLinkId;
import jetbrains.mps.smodel.adapter.structure.MetaAdapterFactory;
import org.jetbrains.mps.openapi.language.SAbstractConcept;
import org.jetbrains.mps.openapi.language.SConcept;
import org.jetbrains.mps.openapi.language.SContainmentLink;
import org.jetbrains.mps.openapi.language.SProperty;
import org.jetbrains.mps.openapi.language.SReferenceLink;
import org.jetbrains.mps.openapi.model.ResolveInfo;
import org.jetbrains.mps.openapi.model.SModel;
import org.jetbrains.mps.openapi.model.SModelReference;
import org.jetbrains.mps.openapi.model.SNode;
import org.jetbrains.mps.openapi.model.SNodeId;
import org.jetbrains.mps.openapi.model.SReference;
import org.jetbrains.mps.openapi.persistence.PersistenceFacade;
import org.mps.server.model.Association;
import org.mps.server.model.AstNode;
import org.mps.server.model.ChildNode;
import org.mps.server.model.Feature;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.PropertyValue;
import org.mps.server.model.TargetRef;
import org.mps.server.rest.dto.AssociationDto;
import org.mps.server.rest.dto.ChildDto;
import org.mps.server.rest.dto.FeatureDto;
import org.mps.server.rest.dto.NodeDto;
import org.mps.server.rest.dto.PropertyDto;
import org.mps.server.rest.dto.TargetDto;

/**
 * Direct mapper between live JetBrains MPS {@link SModel}/{@link SNode} structures,
 * AST domain records, and generated REST DTOs.
 */
public final class NodeCodec {
    public static final SProperty NAME = SNodeUtil.property_INamedConcept_name;
    public static final SProperty PACKAGE = SNodeUtil.property_BaseConcept_virtualPackage;

    private NodeCodec() {
    }

    public static PersistenceFacade persistence() {
        return PersistenceFacade.getInstance();
    }

    public static String id(SNode node) {
        return persistence().asString(node.getNodeId());
    }

    public static SNodeId parseId(String id) {
        if (id == null || id.isBlank()) {
            throw new InvalidInputException("Node ID is required.");
        }
        try {
            final SNodeId parsed = persistence().createNodeId(id);
            if (parsed == null) {
                throw new InvalidInputException("Invalid node ID " + id);
            }
            return parsed;
        } catch (RuntimeException failure) {
            if (failure instanceof InvalidInputException invalid) {
                throw invalid;
            }
            throw new InvalidInputException("Invalid node ID " + id, failure);
        }
    }

    public static SModelReference parseModelReference(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new InvalidInputException("Model reference is required.");
        }
        try {
            final SModelReference parsed = persistence().createModelReference(raw);
            if (parsed == null) {
                throw new InvalidInputException("Invalid MPS model reference " + raw);
            }
            return parsed;
        } catch (RuntimeException failure) {
            if (failure instanceof InvalidInputException invalid) {
                throw invalid;
            }
            throw new InvalidInputException("Invalid MPS model reference " + raw, failure);
        }
    }

    public static String label(SNode node) {
        final String name = node.getConcept().isSubConceptOf(SNodeUtil.concept_INamedConcept) ? node.getProperty(NAME) : null;
        return name == null || name.isBlank() ? node.getConcept().getName() : name;
    }

    public static Feature feature(SAbstractConcept concept) {
        return new Feature(MetaIdHelper.getConcept(concept).serialize(), concept.getQualifiedName());
    }

    public static Feature feature(SProperty property) {
        return new Feature(MetaIdHelper.getProperty(property).serialize(), property.getName());
    }

    public static Feature feature(SReferenceLink link) {
        return new Feature(MetaIdHelper.getAssociation(link).serialize(), link.getName());
    }

    public static Feature feature(SContainmentLink role) {
        return new Feature(MetaIdHelper.getAggregation(role).serialize(), role.getName());
    }

    public static FeatureDto featureDto(SAbstractConcept concept) {
        return new FeatureDto(MetaIdHelper.getConcept(concept).serialize()).name(concept.getQualifiedName());
    }

    public static FeatureDto featureDto(SProperty property) {
        return new FeatureDto(MetaIdHelper.getProperty(property).serialize()).name(property.getName());
    }

    public static FeatureDto featureDto(SReferenceLink link) {
        return new FeatureDto(MetaIdHelper.getAssociation(link).serialize()).name(link.getName());
    }

    public static FeatureDto featureDto(SContainmentLink role) {
        return new FeatureDto(MetaIdHelper.getAggregation(role).serialize()).name(role.getName());
    }

    public static SConcept concept(Feature feature) {
        try {
            return MetaAdapterFactory.getConcept(SConceptId.deserialize(feature.id()), feature.name());
        } catch (RuntimeException failure) {
            throw new InvalidInputException("Invalid concept feature ID " + feature.id(), failure);
        }
    }

    public static SProperty property(Feature feature) {
        try {
            return MetaAdapterFactory.getProperty(SPropertyId.deserialize(feature.id()), feature.name());
        } catch (RuntimeException failure) {
            throw new InvalidInputException("Invalid property feature ID " + feature.id(), failure);
        }
    }

    public static SReferenceLink reference(Feature feature) {
        try {
            return MetaAdapterFactory.getReferenceLink(SReferenceLinkId.deserialize(feature.id()), feature.name());
        } catch (RuntimeException failure) {
            throw new InvalidInputException("Invalid reference feature ID " + feature.id(), failure);
        }
    }

    public static SContainmentLink role(Feature feature) {
        try {
            return MetaAdapterFactory.getContainmentLink(SContainmentLinkId.deserialize(feature.id()), feature.name());
        } catch (RuntimeException failure) {
            throw new InvalidInputException("Invalid role feature ID " + feature.id(), failure);
        }
    }

    /**
     * Encodes a live MPS {@link SNode} subtree into an immutable {@link AstNode} domain record.
     */
    public static AstNode encode(SNode node) {
        final List<PropertyValue> properties = new ArrayList<>();
        for (final var property : node.getProperties()) {
            if (node.getParent() == null && PACKAGE.equals(property)) {
                continue;
            }
            properties.add(new PropertyValue(feature(property), node.getProperty(property)));
        }
        properties.sort(Comparator.comparing(p -> p.feature().id()));

        final List<Association> references = new ArrayList<>();
        for (final var reference : node.getReferences()) {
            references.add(new Association(feature(reference.getLink()), target(reference, node.getModel())));
        }
        references.sort(Comparator.comparing(r -> r.feature().id()));

        final List<ChildNode> children = new ArrayList<>();
        for (final var child : node.getChildren()) {
            children.add(new ChildNode(feature(child.getContainmentLink()), encode(child)));
        }
        return new AstNode(id(node), feature(node.getConcept()), properties, references, children);
    }

    /**
     * Encodes a live MPS {@link SNode} subtree directly into a REST {@link NodeDto}.
     */
    public static NodeDto encodeDto(SNode node) {
        final List<PropertyDto> properties = new ArrayList<>();
        for (final var property : node.getProperties()) {
            if (node.getParent() == null && PACKAGE.equals(property)) {
                continue;
            }
            properties.add(new PropertyDto(featureDto(property)).value(node.getProperty(property)));
        }
        properties.sort(Comparator.comparing(p -> p.getFeature().getId()));

        final List<AssociationDto> references = new ArrayList<>();
        for (final var reference : node.getReferences()) {
            final TargetRef ref = target(reference, node.getModel());
            final TargetDto dtoTarget = ref == null ? null : new TargetDto().model(ref.model()).node(ref.node()).hint(ref.hint());
            references.add(new AssociationDto(featureDto(reference.getLink())).target(dtoTarget));
        }
        references.sort(Comparator.comparing(r -> r.getFeature().getId()));

        final List<ChildDto> children = new ArrayList<>();
        for (final var child : node.getChildren()) {
            children.add(new ChildDto(featureDto(child.getContainmentLink()), encodeDto(child)));
        }
        return new NodeDto(featureDto(node.getConcept()), properties, references, children).id(id(node));
    }

    public static TargetRef target(SReference reference, SModel model) {
        if (reference == null) {
            return null;
        }
        final String hint = switch (reference) {
            case StaticReference staticRef -> staticRef.getResolveInfo();
            case DynamicReference dynamicRef -> dynamicRef.getResolveInfo();
            default -> null;
        };
        final var targetModel = reference.getTargetSModelReference();
        final String serializedModel = targetModel == null || targetModel.equals(model.getReference()) ? null : persistence().asString(targetModel);
        final String targetNode = reference.getTargetNodeId() == null ? null : persistence().asString(reference.getTargetNodeId());
        return new TargetRef(serializedModel, targetNode, hint);
    }

    public static SNode resolve(SModel model, TargetRef target) {
        if (target == null || target.node() == null) {
            return null;
        }
        final SModel targetModel = target.model() == null ? model : parseModelReference(target.model()).resolve(model.getRepository());
        return targetModel == null ? null : targetModel.getNode(parseId(target.node()));
    }

    public static void setTarget(SNode source, SReferenceLink link, TargetRef target) {
        if (target == null) {
            source.setReferenceTarget(link, null);
        } else if (target.node() == null) {
            source.setReference(link, ResolveInfo.of(target.hint()));
        } else if (target.model() == null) {
            source.setReference(link, ResolveInfo.of(parseId(target.node()), target.hint()));
        } else {
            final var pointer = new SNodePointer(parseModelReference(target.model()), parseId(target.node()));
            source.setReference(link, ResolveInfo.of(pointer, target.hint()));
        }
    }

    /**
     * Materializes an {@link AstNode} subtree inside {@code model}, rejecting duplicate node IDs.
     */
    public static SNode instantiate(SModel model, AstNode data) {
        return instantiate(model, data, new HashSet<>());
    }

    private static SNode instantiate(SModel model, AstNode data, Set<SNodeId> ids) {
        final SNodeId id = parseId(data.id());
        if (!ids.add(id) || model.getNode(id) != null) {
            throw new InvalidInputException("Duplicate node ID " + data.id());
        }
        final SNode node = model.createNode(concept(data.concept()), id);
        for (final var property : data.properties()) {
            node.setProperty(property(property.feature()), property.value());
        }
        for (final var reference : data.references()) {
            setTarget(node, reference(reference.feature()), reference.target());
        }
        for (final var child : data.children()) {
            node.addChild(role(child.role()), instantiate(model, child.node(), ids));
        }
        return node;
    }
}
