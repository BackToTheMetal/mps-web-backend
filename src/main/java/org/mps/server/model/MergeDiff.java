package org.mps.server.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class MergeDiff {
    private record Location(
            AstNode node,
            String parent,
            Feature role,
            int depth) {
    }

    private record Key(
            MergeFieldKind kind,
            String id) {
    }

    private record Value(
            String name,
            Object value) {
    }

    private MergeDiff() {
    }

    public static List<MergeNode> nodes(String root, AstRoot before, AstRoot after, AstRoot target, boolean threeWay) {
        final var left = index(before);
        final var right = index(after);
        final var current = index(target);
        final var ids = new LinkedHashSet<>(right.keySet());
        ids.addAll(left.keySet());
        ids.addAll(current.keySet());
        final var changes = new ArrayList<MergeNode>();
        for (final String id : ids) {
            final Location first = left.get(id);
            final Location last = right.get(id);
            final Location ours = current.get(id);
            final boolean isRoot = id.equals(root);
            final var fields = fields(values(first, isRoot ? before : null), values(last, isRoot ? after : null), values(ours, isRoot ? target : null), threeWay);
            boolean incoming = fields.stream().anyMatch(field -> !Objects.equals(field.before(), field.after()));
            incoming |= compareOrder(first, last, ours, threeWay, fields);
            if (fields.isEmpty()) {
                continue;
            }
            final var visible = last != null ? last : first != null ? first : ours;
            final MergeNodeKind kind = !incoming ? MergeNodeKind.TARGET_ONLY
                    : first == null ? MergeNodeKind.ADDED : last == null ? MergeNodeKind.DELETED : MergeNodeKind.MODIFIED;
            changes.add(new MergeNode(id, label(visible.node()), visible.node().concept().name(), visible.depth(), kind, fields));
        }
        return changes;
    }

    private static Map<String, Location> index(AstRoot root) {
        final var result = new LinkedHashMap<String, Location>();
        if (root != null) {
            index(root.tree(), null, null, 0, result);
        }
        return result;
    }

    private static void index(AstNode node, String parent, Feature role, int depth, Map<String, Location> index) {
        index.put(node.id(), new Location(node, parent, role, depth));
        for (final ChildNode child : node.children()) {
            index(child.node(), node.id(), child.role(), depth + 1, index);
        }
    }

    private static String label(AstNode node) {
        return node.properties().stream().filter(p -> "name".equals(p.feature().name()) && p.value() != null && !p.value().isBlank()).map(PropertyValue::value).findFirst()
                .orElseGet(() -> {
                    final String concept = node.concept().name();
                    return concept.substring(concept.lastIndexOf('.') + 1);
                });
    }

    private static Map<Key, Value> values(Location location, AstRoot root) {
        if (location == null) {
            return Map.of();
        }
        final var result = new LinkedHashMap<Key, Value>();
        result.put(new Key(MergeFieldKind.NODE, "presence"), new Value("Presence", "Present"));
        result.put(new Key(MergeFieldKind.NODE, "concept"), new Value("Concept", location.node().concept()));
        if (root != null) {
            result.put(new Key(MergeFieldKind.ROOT, "folder"), new Value("Folder", root.folder()));
        }
        if (location.parent() != null) {
            result.put(new Key(MergeFieldKind.CONTAINMENT, "parent"), new Value("Parent", location.parent()));
            result.put(new Key(MergeFieldKind.CONTAINMENT, "role"), new Value("Role", location.role()));
        }
        for (final var property : location.node().properties()) {
            result.put(new Key(MergeFieldKind.PROPERTY, property.feature().id()), new Value(property.feature().name(), property.value()));
        }
        for (final var reference : location.node().references()) {
            result.put(new Key(MergeFieldKind.REFERENCE, reference.feature().id()), new Value(reference.feature().name(), reference.target()));
        }
        return result;
    }

    private static List<MergeField> fields(Map<Key, Value> before, Map<Key, Value> after, Map<Key, Value> target, boolean threeWay) {
        final var keys = new LinkedHashSet<>(after.keySet());
        keys.addAll(before.keySet());
        keys.addAll(target.keySet());
        final var fields = new ArrayList<MergeField>();
        for (final Key key : keys) {
            final var first = before.get(key);
            final var last = after.get(key);
            final var ours = target.get(key);
            final Object left = first == null ? null : first.value();
            final Object right = last == null ? null : last.value();
            final Object current = ours == null ? null : ours.value();
            if (!Objects.equals(left, right) || (threeWay && !Objects.equals(left, current))) {
                final Value label = last != null ? last : first != null ? first : ours;
                fields.add(new MergeField(key.kind(), label.name(), left, current, right));
            }
        }
        return fields;
    }

    private static boolean compareOrder(Location before, Location after, Location target, boolean threeWay, List<MergeField> fields) {
        final var from = children(before);
        final var to = children(after);
        final var ours = children(target);
        final var roles = new LinkedHashSet<>(from.keySet());
        roles.addAll(to.keySet());
        roles.addAll(ours.keySet());
        boolean incoming = false;
        for (final Feature role : roles) {
            final var left = from.getOrDefault(role, List.of());
            final var right = to.getOrDefault(role, List.of());
            final var current = ours.getOrDefault(role, List.of());
            final boolean reordered = reordered(left, right);
            if (reordered || (threeWay && reordered(left, current))) {
                fields.add(new MergeField(MergeFieldKind.CONTAINMENT, role.name() + " order", left, threeWay ? current : null, right));
            }
            incoming |= reordered;
        }
        return incoming;
    }

    private static Map<Feature, List<String>> children(Location location) {
        if (location == null || location.node().children().isEmpty()) {
            return Map.of();
        }
        final var roles = new LinkedHashMap<Feature, List<String>>();
        for (final ChildNode child : location.node().children()) {
            roles.computeIfAbsent(child.role(), ignored -> new ArrayList<>()).add(child.node().id());
        }
        return roles;
    }

    private static boolean reordered(List<String> before, List<String> after) {
        if (before.equals(after) || before.size() < 2 || after.size() < 2) {
            return false;
        }
        final var positions = new HashMap<String, Integer>();
        for (int i = 0; i < before.size(); i++) {
            positions.put(before.get(i), i);
        }
        int last = -1;
        for (final String id : after) {
            final Integer index = positions.get(id);
            if (index != null) {
                if (index < last) {
                    return true;
                }
                last = index;
            }
        }
        return false;
    }
}
