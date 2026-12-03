package org.mps.server.model;

public record MergeField(
        String kind,
        String name,
        Object before,
        Object target,
        Object after) {
}
