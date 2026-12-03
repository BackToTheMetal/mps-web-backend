package org.mps.server.model;

public record ModelEdit(
        String model,
        EditCommand edit) {
}
