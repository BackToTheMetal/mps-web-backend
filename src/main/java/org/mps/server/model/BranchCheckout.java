package org.mps.server.model;

import java.util.Map;

public record BranchCheckout(
        BranchKey key,
        String name,
        long sequence,
        WorkingCopyState state,
        Manifest manifest,
        long publishedAt,
        Map<String, Map<String, Long>> rootVersions) {

    public long rootVersion(RootKey rootKey) {
        return rootVersions.getOrDefault(rootKey.model(), Map.of()).getOrDefault(rootKey.node(), 0L);
    }

    public BranchInfo branchInfo() {
        return new BranchInfo(key.branch(), name, state.head());
    }
}
