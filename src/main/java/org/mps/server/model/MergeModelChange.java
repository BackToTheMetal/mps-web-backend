package org.mps.server.model;

public record MergeModelChange(
        String model,
        String name,
        String kind) {
}
