package org.mps.server.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Category of a field entry inside a {@link MergeNode}.
 */
public enum MergeFieldKind {
    NODE("Node"),
    ROOT("Root"),
    CONTAINMENT("Containment"),
    PROPERTY("Property"),
    REFERENCE("Reference");

    private final String wire;

    MergeFieldKind(String wire) {
        this.wire = wire;
    }

    @JsonValue
    public String wire() {
        return wire;
    }

    @JsonCreator
    public static MergeFieldKind fromWire(String value) {
        return Enums.fromWire(MergeFieldKind.class, MergeFieldKind::wire, value);
    }
}
