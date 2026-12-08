package org.mps.server.model;

public record MergeField(
        MergeFieldKind kind,
        String name,
        Object before,
        Object target,
        Object after) {
}
