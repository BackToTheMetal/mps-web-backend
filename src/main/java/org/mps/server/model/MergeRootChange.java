package org.mps.server.model;

public record MergeRootChange(
        RootSummary root,
        MergeChangeKind kind,
        String model) {
}
