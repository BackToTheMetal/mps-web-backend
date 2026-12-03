package org.mps.server.model;

public record TargetRef(
        String model,
        String node,
        String hint) {
}
