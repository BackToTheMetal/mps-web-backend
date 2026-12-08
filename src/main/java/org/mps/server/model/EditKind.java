package org.mps.server.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Discriminator for {@link EditCommand} operations submitted to a working copy.
 */
public enum EditKind {
    ADD("add"),
    REMOVE("remove"),
    MOVE("move"),
    PROPERTY("property"),
    REFERENCE("reference"),
    FOLDER("folder"),
    INSTANTIATE_TEMPLATE("instantiateTemplate"),
    CREATE_CHILD("createChild"),
    CREATE_ROOT("createRoot");

    private final String wire;

    EditKind(String wire) {
        this.wire = wire;
    }

    @JsonValue
    public String wire() {
        return wire;
    }

    @JsonCreator
    public static EditKind fromWire(String value) {
        return Enums.fromWire(EditKind.class, EditKind::wire, value);
    }
}
