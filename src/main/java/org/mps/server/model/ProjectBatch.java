package org.mps.server.model;

import java.util.List;

public record ProjectBatch(
        String id,
        WorkingCopyState state,
        List<ModelEdit> changes,
        List<RootKey> roots,
        List<ModelInfo> models) {

    public ProjectBatch {
        changes = changes == null ? List.of() : List.copyOf(changes);
        roots = roots == null ? List.of() : List.copyOf(roots);
        models = models == null ? List.of() : List.copyOf(models);
    }
}
