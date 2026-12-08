package org.mps.server.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

class MergeDiffTest {
    private static final Feature ROOT = new Feature("c:root", "pkg.Plan");
    private static final Feature CHILD = new Feature("c:child", "pkg.Rule");
    private static final Feature ROLE = new Feature("r:rules", "rules");
    private static final Feature NAME = new Feature("p:name", "name");

    @Test
    void producesThreeWayPropertyAndSiblingOrderDiffs() {
        final var r1 = new AstNode("c1", CHILD, List.of(new PropertyValue(NAME, "R1")), List.of(), List.of());
        final var r2 = new AstNode("c2", CHILD, List.of(new PropertyValue(NAME, "R2")), List.of(), List.of());

        final var base = new AstRoot("Old", new AstNode("root", ROOT, List.of(new PropertyValue(NAME, "Base")), List.of(),
                List.of(new ChildNode(ROLE, r1), new ChildNode(ROLE, r2))));
        final var target = new AstRoot("Old", new AstNode("root", ROOT, List.of(new PropertyValue(NAME, "Ours")), List.of(),
                List.of(new ChildNode(ROLE, r1), new ChildNode(ROLE, r2))));
        final var source = new AstRoot("New", new AstNode("root", ROOT, List.of(new PropertyValue(NAME, "Theirs")), List.of(),
                List.of(new ChildNode(ROLE, r2), new ChildNode(ROLE, r1))));

        final var diff = MergeDiff.nodes("root", base, source, target, true);
        assertEquals(1, diff.size());
        final var rootDiff = diff.getFirst();
        assertEquals(MergeNodeKind.MODIFIED, rootDiff.kind());
        assertTrue(rootDiff.fields().stream().anyMatch(f -> "Folder".equals(f.name()) && "Old".equals(f.before()) && "New".equals(f.after())));
        assertTrue(rootDiff.fields().stream().anyMatch(f -> "name".equals(f.name()) && "Ours".equals(f.target()) && "Theirs".equals(f.after())));
        assertTrue(rootDiff.fields().stream().anyMatch(f -> f.kind() == MergeFieldKind.CONTAINMENT && f.name().endsWith("order")));
    }
}
