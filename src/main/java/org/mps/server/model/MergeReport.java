package org.mps.server.model;

import java.util.List;

public record MergeReport(
        MergeStatus status,
        String before,
        String after,
        String target,
        List<MergeRootChange> roots,
        List<MergeConflict> conflicts,
        List<MergeModelChange> models) {

    public MergeReport {
        roots = roots == null ? List.of() : List.copyOf(roots);
        conflicts = conflicts == null ? List.of() : List.copyOf(conflicts);
        models = models == null ? List.of() : List.copyOf(models);
    }
}
