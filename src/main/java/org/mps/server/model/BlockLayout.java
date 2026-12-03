package org.mps.server.model;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class BlockLayout {
    private static final long ORDER_GAP = 1L << 32;
    private static final ObjectMapper CANONICAL_MAPPER = new ObjectMapper().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    private static final TypeReference<TreeMap<String, NodeRecord>> BLOCK_TYPE = new TypeReference<>() {
    };

    private final int targetBytes;

    public record NodeRecord(
            Feature concept,
            List<PropertyValue> properties,
            List<Association> references,
            String parent,
            Feature role,
            long order) {
    }

    public record Block(
            Map<String, NodeRecord> nodes) {
        public Block {
            nodes = Collections.unmodifiableMap(new TreeMap<>(nodes));
        }

        public String toJson() {
            try {
                return CANONICAL_MAPPER.writeValueAsString(nodes);
            } catch (JsonProcessingException failure) {
                throw new IllegalStateException("Failed to serialize node block.", failure);
            }
        }

        public static Block parse(String json) {
            try {
                return new Block(CANONICAL_MAPPER.readValue(json, BLOCK_TYPE));
            } catch (JsonProcessingException failure) {
                throw new IllegalStateException("Invalid node block payload.", failure);
            }
        }
    }

    public record Layout(
            Map<String, Block> blocks) {
        public static Layout empty() {
            return new Layout(new LinkedHashMap<>());
        }
    }

    private record Pending(
            AstNode node,
            String parent,
            Feature role,
            long order) {
    }

    private static final class Candidate {
        final String id;
        final NodeRecord node;
        final long cost;
        final boolean leaf;
        long subtreeCost;
        int end;

        Candidate(String id, NodeRecord node, long cost, boolean leaf, int end) {
            this.id = id;
            this.node = node;
            this.cost = cost;
            this.leaf = leaf;
            this.subtreeCost = cost;
            this.end = end;
        }
    }

    public BlockLayout(int targetBytes) {
        if (targetBytes < 1) {
            throw new IllegalArgumentException("Block payload target must be positive.");
        }
        this.targetBytes = targetBytes;
    }

    public Layout plan(AstNode root, Layout previous) {
        final var output = Layout.empty();
        final var priorNodes = new HashMap<String, NodeRecord>();
        previous.blocks().values().forEach(block -> priorNodes.putAll(block.nodes()));
        final var ordered = flatten(root, priorNodes);
        final var pages = pack(ordered, previous.blocks());
        for (final var page : pages) {
            final String anchor = page.getFirst().id;
            final var records = new TreeMap<String, NodeRecord>();
            for (final var item : page) {
                records.put(item.id, item.node);
            }
            output.blocks().put(anchor, new Block(records));
        }
        return output;
    }

    private List<Candidate> flatten(AstNode root, Map<String, NodeRecord> previous) {
        final var nodes = new HashMap<String, Candidate>();
        final var ordered = new ArrayList<Candidate>();
        final var pending = new ArrayDeque<Pending>();
        pending.push(new Pending(root, null, null, 0));
        while (!pending.isEmpty()) {
            final var item = pending.pop();
            final var node = item.node();
            final var record = new NodeRecord(node.concept(), node.properties(), node.references(), item.parent(), item.role(), item.order());
            final long cost = entryCost(node.id(), record);
            final var candidate = new Candidate(node.id(), record, cost, node.children().isEmpty(), ordered.size() + 1);
            if (nodes.put(node.id(), candidate) != null) {
                throw new InvalidInputException("Duplicate node ID " + node.id() + ".");
            }
            ordered.add(candidate);

            final long[] keys = siblingOrder(node.id(), node.children(), previous);
            for (int index = node.children().size() - 1; index >= 0; index--) {
                final var child = node.children().get(index);
                pending.push(new Pending(child.node(), node.id(), child.role(), keys[index]));
            }
        }
        for (final var item : ordered.reversed()) {
            if (item.node.parent() == null) {
                continue;
            }
            final var parent = nodes.get(item.node.parent());
            parent.subtreeCost += item.subtreeCost;
            parent.end = Math.max(parent.end, item.end);
        }
        return ordered;
    }

    private List<List<Candidate>> pack(List<Candidate> ordered, Map<String, Block> previous) {
        if (1 + ordered.getFirst().subtreeCost <= targetBytes) {
            return List.of(ordered);
        }
        final int[] nextAnchor = new int[ordered.size()];
        int boundary = ordered.size();
        for (int index = ordered.size() - 1; index >= 0; index--) {
            nextAnchor[index] = boundary;
            if (previous.containsKey(ordered.get(index).id)) {
                boundary = index;
            }
        }
        final var pages = new ArrayList<List<Candidate>>();
        List<Candidate> page = new ArrayList<>();
        long bytes = 1;
        for (int index = 0; index < ordered.size(); ) {
            final var node = ordered.get(index);
            final boolean whole = 1 + node.subtreeCost <= targetBytes && nextAnchor[index] >= node.end;
            final int end = whole ? node.end : index + 1;
            final long needed = whole ? node.subtreeCost : node.cost;
            if (!page.isEmpty() && (bytes + needed > targetBytes || previous.containsKey(node.id))) {
                pages.add(page);
                page = new ArrayList<>();
                bytes = 1;
            }
            page.addAll(ordered.subList(index, end));
            bytes += needed;
            index = end;
        }
        if (!page.isEmpty()) {
            pages.add(page);
        }
        if (previous.isEmpty() && pages.size() > 1) {
            balanceSiblingTail(pages.get(pages.size() - 2), pages.getLast());
        }
        return pages;
    }

    private void balanceSiblingTail(List<Candidate> previous, List<Candidate> tail) {
        final var last = tail.getFirst();
        if (tail.size() != 1 || !last.leaf || last.node.parent() == null) {
            return;
        }
        long left = 1 + previous.stream().mapToLong(node -> node.cost).sum();
        long right = 1 + last.cost;
        while (previous.size() > 1) {
            final var node = previous.getLast();
            if (!node.leaf || !last.node.parent().equals(node.node.parent()) || right + node.cost > targetBytes || right + node.cost > left - node.cost) {
                break;
            }
            tail.addFirst(previous.removeLast());
            left -= node.cost;
            right += node.cost;
        }
    }

    private static long entryCost(String id, NodeRecord node) {
        try {
            return (long) utf8Length(CANONICAL_MAPPER.writeValueAsString(id)) + 2 + utf8Length(CANONICAL_MAPPER.writeValueAsString(node));
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Failed to measure node record size.", failure);
        }
    }

    public static int utf8Length(String json) {
        return json.getBytes(StandardCharsets.UTF_8).length;
    }

    private static long[] siblingOrder(String parent, List<ChildNode> children, Map<String, NodeRecord> previous) {
        final long[] oldKeys = new long[children.size()];
        for (int index = 0; index < children.size(); index++) {
            final var priorNode = previous.get(children.get(index).node().id());
            if (priorNode != null && parent.equals(priorNode.parent())) {
                oldKeys[index] = priorNode.order();
            }
        }
        final long[] keys = retainedKeys(oldKeys);
        long lower = 0;
        for (int start = 0; start < keys.length; ) {
            int next = start;
            while (next < keys.length && keys[next] == 0) {
                next++;
            }
            final int gap = next - start;
            final long step = next == keys.length ? Math.min(ORDER_GAP, (Long.MAX_VALUE - lower) / (gap + 1L)) : (keys[next] - lower) / (gap + 1L);
            if (gap > 0 && step == 0) {
                for (int index = 0; index < keys.length; index++) {
                    keys[index] = (index + 1L) * ORDER_GAP;
                }
                return keys;
            }
            for (int index = start; index < next; index++) {
                keys[index] = lower + (index - start + 1L) * step;
            }
            if (next == keys.length) {
                break;
            }
            lower = keys[next];
            start = next + 1;
        }
        return keys;
    }

    private static long[] retainedKeys(long[] oldKeys) {
        final int[] ends = new int[oldKeys.length];
        final int[] predecessor = new int[oldKeys.length];
        int length = 0;
        for (int index = 0; index < oldKeys.length; index++) {
            if (oldKeys[index] == 0) {
                continue;
            }
            int low = 0;
            int high = length;
            while (low < high) {
                final int middle = (low + high) >>> 1;
                if (oldKeys[ends[middle]] < oldKeys[index]) {
                    low = middle + 1;
                } else {
                    high = middle;
                }
            }
            predecessor[index] = low == 0 ? -1 : ends[low - 1];
            ends[low] = index;
            if (low == length) {
                length++;
            }
        }
        final long[] kept = new long[oldKeys.length];
        for (int index = length == 0 ? -1 : ends[length - 1]; index >= 0; index = predecessor[index]) {
            kept[index] = oldKeys[index];
        }
        return kept;
    }

    public static AstNode reconstruct(String root, Layout layout) {
        final var records = new HashMap<String, NodeRecord>();
        final var blockByNode = new HashMap<String, String>();
        final var children = new HashMap<String, List<String>>();
        for (final var block : layout.blocks().entrySet()) {
            check(block.getValue().nodes().containsKey(block.getKey()), root, "block anchor is missing");
            for (final var entry : block.getValue().nodes().entrySet()) {
                final String id = entry.getKey();
                final var node = entry.getValue();
                check(node != null && node.concept() != null && node.references() != null && node.properties() != null, root, "node record is incomplete");
                check(records.put(id, node) == null, root, "duplicate node " + id);
                blockByNode.put(id, block.getKey());
                if (node.parent() == null) {
                    check(id.equals(root) && node.order() == 0 && node.role() == null, root, "unexpected root node " + id);
                } else {
                    check(node.order() > 0 && node.role() != null, root, "invalid containment for node " + id);
                    children.computeIfAbsent(node.parent(), ignored -> new ArrayList<>()).add(id);
                }
            }
        }
        check(records.containsKey(root) && records.get(root).parent() == null, root, "root node is missing");
        final Comparator<String> byOrder = Comparator.<String>comparingLong(id -> records.get(id).order()).thenComparing(Comparator.naturalOrder());
        children.values().forEach(siblings -> {
            siblings.sort(byOrder);
            for (int i = 1; i < siblings.size(); i++) {
                check(records.get(siblings.get(i - 1)).order() != records.get(siblings.get(i)).order(), root, "duplicate sibling position for node " + siblings.get(i));
            }
        });

        final var ordered = new ArrayList<String>();
        final var seenBlocks = new HashSet<String>();
        final var pending = new ArrayDeque<String>();
        pending.push(root);
        String activeBlock = null;
        while (!pending.isEmpty()) {
            final String id = pending.pop();
            final String block = blockByNode.get(id);
            if (!block.equals(activeBlock)) {
                check(block.equals(id) && seenBlocks.add(block), root, "block " + block + " is out of tree order");
                activeBlock = block;
            }
            ordered.add(id);
            for (final String child : children.getOrDefault(id, List.of()).reversed()) {
                pending.push(child);
            }
        }
        check(ordered.size() == records.size(), root, "containment is disconnected or cyclic");

        final var assembled = new HashMap<String, AstNode>();
        for (final String id : ordered.reversed()) {
            final var record = records.get(id);
            final var nested = children.getOrDefault(id, List.of()).stream().map(child -> new ChildNode(records.get(child).role(), assembled.get(child))).toList();
            assembled.put(id, new AstNode(id, record.concept(), record.properties(), record.references(), nested));
        }
        return assembled.get(root);
    }

    private static void check(boolean valid, String root, String reason) {
        if (!valid) {
            throw new IllegalStateException("Invalid block tree " + root + ": " + reason + ".");
        }
    }
}
