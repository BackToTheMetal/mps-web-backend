package org.mps.server.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Outcome status of a {@link MergeReport}.
 */
public enum MergeStatus {
    ALREADY_MERGED("already-merged"),
    CONFLICTED("conflicted"),
    MERGED("merged");

    private final String wire;

    MergeStatus(String wire) {
        this.wire = wire;
    }

    @JsonValue
    public String wire() {
        return wire;
    }

    @JsonCreator
    public static MergeStatus fromWire(String value) {
        return Enums.fromWire(MergeStatus.class, MergeStatus::wire, value);
    }
}
