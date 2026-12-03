package org.mps.server.model;

public record WorkingCopyState(
        String epoch,
        long revision,
        String head,
        long pendingEdits,
        int changedRoots,
        boolean busy) {
}
