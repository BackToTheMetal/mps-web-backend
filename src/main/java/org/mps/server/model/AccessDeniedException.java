package org.mps.server.model;

/**
 * Thrown when the authenticated caller lacks the required permission for a resource.
 */
public final class AccessDeniedException extends DomainException {
    public AccessDeniedException(String message) {
        super(message);
    }
}
