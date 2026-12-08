package org.mps.server.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Operation type recorded for idempotency {@link Receipt}s and Dolt publication intents.
 */
public enum ReceiptOperation {
    EDIT("edit"),
    MODEL("model"),
    DISCARD("discard"),
    COMMIT("commit"),
    MERGE("merge"),
    UPGRADE("upgrade");

    private final String wire;

    ReceiptOperation(String wire) {
        this.wire = wire;
    }

    @JsonValue
    public String wire() {
        return wire;
    }

    @JsonCreator
    public static ReceiptOperation fromWire(String value) {
        return Enums.fromWire(ReceiptOperation.class, ReceiptOperation::wire, value);
    }
}
