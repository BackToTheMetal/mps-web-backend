package org.mps.server.model;

public final class NotFoundException extends DomainException {
    public NotFoundException(String message) {
        super(message);
    }
}
