package org.mps.server.model;

import java.util.List;

public record CommitInfo(
        String id,
        String parent,
        String message,
        String time,
        int edits,
        List<String> parents) {

    public CommitInfo {
        parents = parents == null ? (parent == null ? List.of() : List.of(parent)) : List.copyOf(parents);
    }
}
