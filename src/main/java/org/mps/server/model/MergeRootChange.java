package org.mps.server.model;

public record MergeRootChange(
        RootSummary root,
        String kind,
        String model) {
}
