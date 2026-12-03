package org.mps.server.model;

public record BranchKey(
        String repository,
        String branch) {
}
