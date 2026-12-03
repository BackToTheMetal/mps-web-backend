package org.mps.server.model;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public record Manifest(
        Map<String, ModelInfo> models,
        Map<String, Map<String, RootBlocks>> roots) {
    private static final Comparator<RootSummary> ROOT_ORDER = Comparator.comparing(RootSummary::folder).thenComparing(RootSummary::label).thenComparing(RootSummary::id);

    public record RootBlocks(
            RootSummary summary,
            Map<String, String> blocks) {
        public RootBlocks {
            blocks = blocks == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(blocks));
        }
    }

    public Manifest {
        models = models == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(models));
        final var sorted = new TreeMap<String, Map<String, RootBlocks>>();
        if (roots != null) {
            roots.forEach((model, entries) -> {
                if (entries != null && !entries.isEmpty()) {
                    sorted.put(model, Collections.unmodifiableMap(new TreeMap<>(entries)));
                }
            });
        }
        roots = Collections.unmodifiableMap(sorted);
    }

    public static Manifest empty() {
        return new Manifest(Map.of(), Map.of());
    }

    public Map<String, RootBlocks> roots(String modelId) {
        return roots.getOrDefault(modelId, Map.of());
    }

    public RootBlocks root(RootKey key) {
        return roots(key.model()).get(key.node());
    }

    public List<RootSummary> summaries(String modelId) {
        return roots(modelId).values().stream().map(RootBlocks::summary).sorted(ROOT_ORDER).toList();
    }

    public Set<RootKey> keys() {
        final var result = new TreeSet<RootKey>();
        roots.forEach((model, entries) -> entries.keySet().forEach(node -> result.add(new RootKey(model, node))));
        return result;
    }

    public Set<RootKey> changedRoots(Manifest other) {
        final var keys = keys();
        keys.addAll(other.keys());
        keys.removeIf(key -> Objects.equals(root(key), other.root(key)));
        return keys;
    }

    public ModelInfo requireModel(String idOrReference) {
        final var direct = models.get(idOrReference);
        if (direct != null) {
            return direct;
        }
        return models.values().stream().filter(model -> Objects.equals(model.reference(), idOrReference)).findFirst()
                .orElseThrow(() -> new NotFoundException("Model was not found in this revision."));
    }
}
