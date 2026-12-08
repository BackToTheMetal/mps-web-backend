package org.mps.server.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Change classification for model- and root-level entries in a {@link MergeReport}.
 */
public enum MergeChangeKind {
    ADDED("added"),
    DELETED("deleted"),
    MODIFIED("modified");

    private final String wire;

    MergeChangeKind(String wire) {
        this.wire = wire;
    }

    @JsonValue
    public String wire() {
        return wire;
    }

    @JsonCreator
    public static MergeChangeKind fromWire(String value) {
        return Enums.fromWire(MergeChangeKind.class, MergeChangeKind::wire, value);
    }
}
