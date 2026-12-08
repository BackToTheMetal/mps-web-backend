package org.mps.server.model;

public record Receipt(
        ReceiptOperation operation,
        String id,
        String fingerprint,
        String resultJson) {
}
