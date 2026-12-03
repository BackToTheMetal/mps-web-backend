package org.mps.server.model;

public record RootKey(
        String model,
        String node) implements Comparable<RootKey> {
    @Override
    public int compareTo(RootKey other) {
        final int order = model.compareTo(other.model);
        return order == 0 ? node.compareTo(other.node) : order;
    }
}
