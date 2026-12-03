package org.mps.server.model;

public record MergeConflict(
        String root,
        String node,
        String message,
        String model) {
}
