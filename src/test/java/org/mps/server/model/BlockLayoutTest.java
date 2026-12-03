package org.mps.server.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class BlockLayoutTest {
    private static final Feature ROOT_CONCEPT = new Feature("c:root", "Root");
    private static final Feature CHILD_CONCEPT = new Feature("c:child", "Child");
    private static final Feature ITEM_ROLE = new Feature("r:items", "items");
    private static final Feature NAME_PROP = new Feature("p:name", "name");

    @Test
    void packsSubtreesPreservesAnchorsAndReconstructsAccurately() {
        final var layout = new BlockLayout(350);
        final var children = new ArrayList<ChildNode>();
        for (int i = 1; i <= 6; i++) {
            children.add(new ChildNode(ITEM_ROLE, leaf("n" + i, "Item " + i)));
        }
        final var root = new AstNode("r0", ROOT_CONCEPT, List.of(new PropertyValue(NAME_PROP, "Plan")), List.of(), children);

        final var packed = layout.plan(root, BlockLayout.Layout.empty());
        assertTrue(packed.blocks().size() > 1, "Tree exceeding targetBytes should partition into multiple blocks.");
        assertEquals(root, BlockLayout.reconstruct("r0", packed));

        // Edit one leaf and verify untouched blocks preserve their anchor and payload
        final var updatedChildren = new ArrayList<>(children);
        updatedChildren.set(5, new ChildNode(ITEM_ROLE, leaf("n6", "Updated Item 6")));
        final var edited = new AstNode("r0", ROOT_CONCEPT, List.of(new PropertyValue(NAME_PROP, "Plan")), List.of(), updatedChildren);

        final var repacked = layout.plan(edited, packed);
        assertEquals(edited, BlockLayout.reconstruct("r0", repacked));
        final String firstAnchor = packed.blocks().keySet().iterator().next();
        assertEquals(packed.blocks().get(firstAnchor).toJson(), repacked.blocks().get(firstAnchor).toJson());
    }

    @Test
    void preservesSiblingOrderKeysOnInsertionAndDetectsCorruptBlocks() {
        final var layout = new BlockLayout(256);
        final var initialChildren = List.of(new ChildNode(ITEM_ROLE, leaf("a", "A")), new ChildNode(ITEM_ROLE, leaf("c", "C")));
        final var initial = new AstNode("r0", ROOT_CONCEPT, List.of(), List.of(), initialChildren);
        final var packed = layout.plan(initial, BlockLayout.Layout.empty());

        final var insertedChildren = List.of(new ChildNode(ITEM_ROLE, leaf("a", "A")), new ChildNode(ITEM_ROLE, leaf("b", "B")), new ChildNode(ITEM_ROLE, leaf("c", "C")));
        final var inserted = new AstNode("r0", ROOT_CONCEPT, List.of(), List.of(), insertedChildren);
        final var next = layout.plan(inserted, packed);

        assertEquals(inserted, BlockLayout.reconstruct("r0", next));

        final long orderA = orderOf(next, "a");
        final long orderB = orderOf(next, "b");
        final long orderC = orderOf(next, "c");
        assertTrue(orderA < orderB && orderB < orderC);
        assertEquals(orderOf(packed, "a"), orderA);
        assertEquals(orderOf(packed, "c"), orderC);

        // Missing anchor fails reconstruction
        final var broken = new BlockLayout.Layout(Map.of("wrong-anchor", packed.blocks().values().iterator().next()));
        assertThrows(IllegalStateException.class, () -> BlockLayout.reconstruct("r0", broken));
    }

    private static AstNode leaf(String id, String name) {
        return new AstNode(id, CHILD_CONCEPT, List.of(new PropertyValue(NAME_PROP, name)), List.of(), List.of());
    }

    private static long orderOf(BlockLayout.Layout layout, String id) {
        return layout.blocks().values().stream().filter(b -> b.nodes().containsKey(id)).findFirst().orElseThrow().nodes().get(id).order();
    }
}
