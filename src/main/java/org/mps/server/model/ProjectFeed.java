package org.mps.server.model;

import java.util.List;

public record ProjectFeed(
        WorkingCopyState state,
        List<ProjectBatch> batches,
        boolean reload) {
}
