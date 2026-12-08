package org.mps.server.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Change classification for a {@link MergeNode} entry computed by {@link MergeDiff}.
 */
public enum MergeNodeKind {
    ADDED("added"),
    DELETED("deleted"),
    MODIFIED("modified"),
    TARGET_ONLY("target-only");

    private final String wire;

    MergeNodeKind(String wire) {
        this.wire = wire;
    }

    @JsonValue
    public String wire() {
        return wire;
    }

    @JsonCreator
    public static MergeNodeKind fromWire(String value) {
        return Enums.fromWire(MergeNodeKind.class, MergeNodeKind::wire, value);
    }
}
