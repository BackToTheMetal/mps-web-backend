package org.mps.server.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class BlockSnapshotsTest {
    private static final Feature ROOT = new Feature("c:root", "pkg.MindMap");
    private static final Feature NAME = new Feature("p:name", "name");

    @Test
    void diffProducesMinimalEncodedChangesForModifiedAddedAndDeletedRoots() {
        final var model = new ModelInfo("m1", "r:m1(main.mindmap)", "main", "main.mindmap", List.of(), Map.of());
        final var models = Map.of("m1", model);
        final var snapshots = new BlockSnapshots(4096);

        final var r1 = rootData("r1", "FolderA", "First");
        final var r2 = rootData("r2", "FolderA", "Second");
        final var base = snapshots.update(Manifest.empty(), models, Map.of(
                new RootKey("m1", "r1"), r1,
                new RootKey("m1", "r2"), r2), Map.of());

        final var basePayloads = extractPayloads(base);
        final var r1Edited = rootData("r1", "FolderB", "First Edited");
        final var r3Added = rootData("r3", "FolderC", "Third");
        final var changes = new HashMap<RootKey, RootData>();
        changes.put(new RootKey("m1", "r1"), r1Edited);
        changes.put(new RootKey("m1", "r2"), null);
        changes.put(new RootKey("m1", "r3"), r3Added);
        final var next = snapshots.update(base.manifest(), models, changes, basePayloads);

        final var allNextPayloads = extractPayloads(next);
        final var diff = BlockSnapshots.diff(base.manifest(), next.manifest(), allNextPayloads);

        assertEquals(next.manifest(), diff.manifest());
        assertEquals(3, diff.roots().size());

        final var modified = diff.roots().get(new RootKey("m1", "r1"));
        assertFalse(modified.deleted());
        assertEquals("FolderB", modified.summary().folder());
        assertEquals(allNextPayloads.get(new RootKey("m1", "r1")), modified.changedPayloads());

        final var deleted = diff.roots().get(new RootKey("m1", "r2"));
        assertTrue(deleted.deleted());
        assertTrue(deleted.anchors().isEmpty());
        assertTrue(deleted.changedPayloads().isEmpty());

        final var added = diff.roots().get(new RootKey("m1", "r3"));
        assertFalse(added.deleted());
        assertEquals(allNextPayloads.get(new RootKey("m1", "r3")), added.changedPayloads());
    }

    @Test
    void diffFailsWhenRequiredPayloadIsMissing() {
        final var model = new ModelInfo("m1", "r:m1(main.mindmap)", "main", "main.mindmap", List.of(), Map.of());
        final var snapshots = new BlockSnapshots(4096);
        final var target = snapshots.update(Manifest.empty(), Map.of("m1", model), Map.of(
                new RootKey("m1", "r1"), rootData("r1", "Folder", "Root")), Map.of());

        assertThrows(IllegalStateException.class, () -> BlockSnapshots.diff(Manifest.empty(), target.manifest(), Map.of()));
    }

    private static RootData rootData(String id, String folder, String name) {
        final var node = new AstNode(id, ROOT, List.of(new PropertyValue(NAME, name)), List.of(), List.of());
        return new RootData(new AstRoot(folder, node), new RootSummary(id, folder, name, ROOT.name()));
    }

    private static Map<RootKey, Map<String, String>> extractPayloads(BlockSnapshots.Encoded encoded) {
        final var out = new java.util.TreeMap<RootKey, Map<String, String>>();
        encoded.roots().forEach((key, value) -> {
            if (!value.deleted()) {
                out.put(key, value.changedPayloads());
            }
        });
        return out;
    }
}
