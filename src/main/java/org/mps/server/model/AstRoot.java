package org.mps.server.model;

public record AstRoot(
        String folder,
        AstNode tree) {
}
