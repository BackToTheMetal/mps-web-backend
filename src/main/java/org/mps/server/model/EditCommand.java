package org.mps.server.model;

public record EditCommand(
        EditKind kind,
        String node,
        String parent,
        Feature feature,
        String before,
        String value,
        TargetRef target,
        AstNode tree,
        String folder) {

    public static EditCommand add(String parent, Feature role, String before, AstNode tree, String folder) {
        return new EditCommand(EditKind.ADD, tree.id(), parent, role, before, null, null, tree, folder);
    }

    public static EditCommand folder(String node, String folder) {
        return new EditCommand(EditKind.FOLDER, node, null, null, null, null, null, null, folder);
    }
}
