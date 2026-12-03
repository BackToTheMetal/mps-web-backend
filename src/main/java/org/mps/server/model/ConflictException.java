package org.mps.server.model;

import java.util.List;

public final class ConflictException extends DomainException {
    private final transient MergeReport report;
    private final transient List<Diagnostic> diagnostics;

    public ConflictException(String message) {
        this(message, null, List.of());
    }

    public ConflictException(String message, MergeReport report, List<Diagnostic> diagnostics) {
        super(message);
        this.report = report;
        this.diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }

    public MergeReport report() {
        return report;
    }

    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }
}
