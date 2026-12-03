package org.mps.server.model;

import java.util.List;

public final class ValidationException extends DomainException {
    private final transient List<Diagnostic> diagnostics;

    public ValidationException(List<Diagnostic> diagnostics) {
        super(diagnostics.isEmpty() ? "Validation failed." : diagnostics.getFirst().message());
        this.diagnostics = List.copyOf(diagnostics);
    }

    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }
}
