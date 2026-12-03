package org.mps.server.model;

public record Diagnostic(
        String model,
        String node,
        String feature,
        String message) {
}
