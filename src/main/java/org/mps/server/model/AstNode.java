package org.mps.server.model;

import java.util.List;

public record AstNode(
        String id,
        Feature concept,
        List<PropertyValue> properties,
        List<Association> references,
        List<ChildNode> children) {

    public AstNode {
        properties = properties == null ? List.of() : List.copyOf(properties);
        references = references == null ? List.of() : List.copyOf(references);
        children = children == null ? List.of() : List.copyOf(children);
    }
}
