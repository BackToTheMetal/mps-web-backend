package org.mps.server.model;

/**
 * Supplies whether security enforcement is active and resolves the authenticated caller.
 */
public interface PrincipalProvider {
    boolean enabled();

    AccessPrincipal currentPrincipal();

    default String adminGroup() {
        return "mps-admins";
    }
}
