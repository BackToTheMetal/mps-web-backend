package org.mps.server.model;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

public class BlockSnapshots {
    private final BlockLayout layout;

    public record EncodedRoot(
            RootKey key,
            RootSummary summary,
            Map<String, String> anchors,
            Map<String, String> changedPayloads,
            boolean deleted) {
    }

    public record Encoded(
            Manifest manifest,
            Map<RootKey, EncodedRoot> roots) {
    }

    public BlockSnapshots(int targetBytes) {
        this.layout = new BlockLayout(targetBytes);
    }

    public Encoded update(Manifest previous, Map<String, ModelInfo> models, Map<RootKey, RootData> changes, Map<RootKey, Map<String, String>> previousBlockPayloads) {

        final var roots = mutableRoots(previous);
        final var encodedRoots = new TreeMap<RootKey, EncodedRoot>();

        changes.forEach((key, change) -> {
            final var group = roots.computeIfAbsent(key.model(), ignored -> new TreeMap<>());
            if (change == null) {
                group.remove(key.node());
                encodedRoots.put(key, new EncodedRoot(key, null, Map.of(), Map.of(), true));
                return;
            }
            final var priorRoot = previous.root(key);
            final var priorPayloads = previousBlockPayloads.getOrDefault(key, Map.of());
            final var priorLayout = parseLayout(priorRoot, priorPayloads);
            final var nextLayout = layout.plan(change.root().tree(), priorLayout);

            final var anchors = new TreeMap<String, String>();
            final var changedPayloads = new TreeMap<String, String>();
            nextLayout.blocks().forEach((anchor, block) -> {
                final String payload = block.toJson();
                final String digest = Digests.sha256(payload);
                anchors.put(anchor, digest);
                final String oldDigest = priorRoot == null ? null : priorRoot.blocks().get(anchor);
                if (!digest.equals(oldDigest)) {
                    changedPayloads.put(anchor, payload);
                }
            });
            group.put(key.node(), new Manifest.RootBlocks(change.summary(), anchors));
            encodedRoots.put(key, new EncodedRoot(key, change.summary(), anchors, changedPayloads, false));
        });

        return new Encoded(new Manifest(models, roots), encodedRoots);
    }

    /**
     * Builds minimal {@link Encoded} root deltas that transform {@code from} into {@code to}
     * using already-encoded payloads supplied for roots present in {@code to}.
     */
    public static Encoded diff(Manifest from, Manifest to, Map<RootKey, Map<String, String>> toPayloads) {
        final var encodedRoots = new TreeMap<RootKey, EncodedRoot>();
        for (final var key : from.changedRoots(to)) {
            final var priorRoot = from.root(key);
            final var nextRoot = to.root(key);
            if (nextRoot == null) {
                encodedRoots.put(key, new EncodedRoot(key, null, Map.of(), Map.of(), true));
                continue;
            }
            final var rootPayloads = toPayloads.getOrDefault(key, Map.of());
            final var changedPayloads = new TreeMap<String, String>();
            nextRoot.blocks().forEach((anchor, digest) -> {
                final String oldDigest = priorRoot == null ? null : priorRoot.blocks().get(anchor);
                if (!digest.equals(oldDigest)) {
                    final String payload = rootPayloads.get(anchor);
                    if (payload == null) {
                        throw new IllegalStateException("Missing block payload for anchor " + anchor + ".");
                    }
                    changedPayloads.put(anchor, payload);
                }
            });
            encodedRoots.put(key, new EncodedRoot(key, nextRoot.summary(), nextRoot.blocks(), changedPayloads, false));
        }
        return new Encoded(to, encodedRoots);
    }

    public static Map<String, Map<String, Manifest.RootBlocks>> mutableRoots(Manifest manifest) {
        final var result = new TreeMap<String, Map<String, Manifest.RootBlocks>>();
        manifest.roots().forEach((id, roots) -> result.put(id, new TreeMap<>(roots)));
        return result;
    }

    public static AstRoot decode(Manifest.RootBlocks root, Map<String, String> anchorPayloads) {
        final var layout = parseLayout(root, anchorPayloads);
        final AstNode tree = BlockLayout.reconstruct(root.summary().id(), layout);
        return new AstRoot(root.summary().folder(), tree);
    }

    private static BlockLayout.Layout parseLayout(Manifest.RootBlocks root, Map<String, String> anchorPayloads) {
        final var result = new HashMap<String, BlockLayout.Block>();
        if (root != null) {
            for (final String anchor : root.blocks().keySet()) {
                final String payload = anchorPayloads.get(anchor);
                if (payload == null) {
                    throw new IllegalStateException("Missing block payload for anchor " + anchor + ".");
                }
                result.put(anchor, BlockLayout.Block.parse(payload));
            }
        }
        return new BlockLayout.Layout(result);
    }
}
