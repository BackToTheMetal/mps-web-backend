package org.mps.server.model;

public sealed class DomainException extends RuntimeException
        permits NotFoundException, ConflictException, ValidationException, UnavailableException, InvalidInputException, AccessDeniedException {
    public DomainException(String message) {
        super(message);
    }

    public DomainException(String message, Throwable cause) {
        super(message, cause);
    }
}
