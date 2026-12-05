package org.mps.server.model;

import java.util.Set;

/**
 * Authenticated caller identity and group memberships.
 */
public record AccessPrincipal(
        String id,
        Set<String> groups) {
    public static final AccessPrincipal SYSTEM = new AccessPrincipal("system", Set.of());
    public static final AccessPrincipal ANONYMOUS = new AccessPrincipal("anonymous", Set.of());

    public AccessPrincipal {
        groups = groups == null ? Set.of() : Set.copyOf(groups);
    }
}
