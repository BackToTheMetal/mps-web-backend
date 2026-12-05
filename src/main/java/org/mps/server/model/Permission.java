package org.mps.server.model;

/**
 * Hierarchical access level ordered from {@link #DENY} through {@link #ADMIN}.
 */
public enum Permission {
    DENY(0),
    READ(1),
    WRITE(2),
    ADMIN(3);

    private final int rank;

    Permission(int rank) {
        this.rank = rank;
    }

    public boolean allows(Permission required) {
        return this != DENY && this.rank >= required.rank;
    }

    public Permission max(Permission other) {
        if (other == null) {
            return this;
        }
        return this.rank >= other.rank ? this : other;
    }
}
