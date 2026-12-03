package org.mps.server.model;

public record Receipt(
        String operation,
        String id,
        String fingerprint,
        String resultJson) {
}
