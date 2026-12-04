package org.mps.server.mps;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import org.jetbrains.mps.openapi.model.SModel;
import org.mps.server.model.AstNode;
import org.mps.server.model.Diagnostic;
import org.mps.server.model.InvalidInputException;

/**
 * ServiceLoader / plugin SPI for compiled MPS languages, templates, validation, and migrations.
 */
public interface LanguageProvider {
    String id();

    Set<String> languages();

    default Path project() {
        return null;
    }

    /**
     * Optional MPS platform plugins required by this provider, mapped from plugin folder name to plugin ID.
     */
    default Map<String, String> mpsPlugins() {
        return Map.of();
    }

    default List<String> importedModels() {
        return List.of();
    }

    /**
     * Each declared release maps dependency/language names to pinned version strings.
     */
    default Map<Integer, Map<String, String>> releases() {
        return Map.of(0, Map.of());
    }

    default void validate(RepositoryRevision revision, Consumer<Diagnostic> diagnostics) {
    }

    /**
     * Execute a custom migration step from {@code fromVersion} to {@code fromVersion + 1}.
     * Return {@code false} to delegate to the compiled native MPS migration aspect.
     */
    default boolean migrate(int fromVersion, MigrationContext context) {
        return false;
    }

    default void initialize(Function<String, SModel> models) {
    }

    default AstNode template(MemoryModel model, String template, String name) {
        throw new InvalidInputException("The selected model does not support template instantiation.");
    }

    default void seedSampleRoots(MemoryModel model) {
    }
}
