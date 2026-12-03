package org.mps.server.model;

import java.util.List;

public record MergeNode(
        String id,
        String label,
        String concept,
        int depth,
        String kind,
        List<MergeField> fields) {
}
