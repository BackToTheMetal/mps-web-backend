package org.mps.server.mps;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.mps.server.model.ConflictException;
import org.mps.server.model.Diagnostic;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.RootData;
import org.mps.server.model.RootKey;
import org.mps.server.model.ValidationException;
import org.springframework.stereotype.Component;

/**
 * Orchestrates stepwise language-release upgrades and migrations across a {@link RepositoryRevision}.
 */
@Component
public class LanguageUpgrades {
    public record Step(
            String provider,
            int from,
            int to) {
    }

    public record Candidate(
            Map<String, ModelInfo> models,
            Map<RootKey, RootData> roots,
            List<Step> steps,
            List<String> affectedModels) {
    }

    private final MpsRuntime runtime;
    private final CandidateValidator validator;

    public LanguageUpgrades(MpsRuntime runtime, CandidateValidator validator) {
        this.runtime = runtime;
        this.validator = validator;
    }

    /**
     * Upgrades all models using {@code provider} step by step to {@code target}, validates the result, and captures a candidate snapshot.
     */
    public Candidate upgrade(RepositoryRevision revision, String provider, int target) {
        final var affected = revision.metadata().values().stream().filter(model -> model.languages().containsKey(provider)).map(ModelInfo::id).sorted().toList();
        if (affected.isEmpty()) {
            throw new ConflictException("No models on this branch use " + provider + ".");
        }
        final var versions = affected.stream().map(model -> revision.metadata().get(model).languages().get(provider).version()).distinct().toList();
        if (versions.size() != 1) {
            throw new ConflictException("Resolve mixed " + provider + " releases on this branch before upgrading.");
        }
        final int current = versions.getFirst();
        if (target <= current) {
            throw new ConflictException("Choose a newer " + provider + " release than " + current + ".");
        }
        runtime.version(provider, target);
        final var steps = new ArrayList<Step>();
        final var nativeMigrations = new NativeMigrations(runtime, provider, revision);
        for (int from = current; from < target; from++) {
            final var source = runtime.version(provider, from);
            final var destination = runtime.version(provider, from + 1);
            final var context = new MigrationContext(revision, source, destination, () -> nativeMigrations.run(source, destination));
            try {
                if (!runtime.provider(provider).migrate(from, context)) {
                    context.runNative();
                }
                context.rewriteReferences();
                affected.forEach(model -> revision.updateLanguages(revision.metadata().get(model).withLanguage(provider, destination)));
            } catch (IllegalArgumentException | IllegalStateException failure) {
                final String message = "Migration " + provider + " " + from + " -> " + (from + 1) + " failed: " + failure.getMessage();
                throw new ValidationException(affected.stream().map(model -> new Diagnostic(model, null, "languages", message)).toList());
            }
            steps.add(new Step(provider, from, from + 1));
        }
        final var diagnostics = validator.validate(revision);
        if (!diagnostics.isEmpty()) {
            throw new ValidationException(diagnostics);
        }
        return new Candidate(revision.metadata(), revision.capture(), List.copyOf(steps), affected);
    }
}
