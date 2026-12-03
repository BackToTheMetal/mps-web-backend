package org.mps.server.mps;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jetbrains.mps.lang.migration.runtime.base.MigrationScript;
import jetbrains.mps.lang.migration.runtime.base.MigrationScriptReference;
import org.jetbrains.mps.openapi.model.SNode;
import org.jetbrains.mps.openapi.module.SModule;
import org.mps.server.model.LanguageVersion;

/**
 * Executes compiled native MPS {@link MigrationScript} steps in dependency order for a language upgrade.
 */
final class NativeMigrations {
    private final Map<MigrationScriptReference, Map<SModule, SNode>> completed = new HashMap<>();
    private final MpsRuntime runtime;
    private final String provider;
    private final RepositoryRevision revision;

    NativeMigrations(MpsRuntime runtime, String provider, RepositoryRevision revision) {
        this.runtime = runtime;
        this.provider = provider;
        this.revision = revision;
    }

    void run(LanguageVersion from, LanguageVersion to) {
        final var scripts = new LinkedHashMap<MigrationScriptReference, MigrationScript>();
        for (final var language : runtime.nativeLanguages(provider)) {
            final String name = language.getNamespace();
            final int after = languageVersion(to, name);
            for (int version = languageVersion(from, name); version < after; version++) {
                final var ref = new MigrationScriptReference(language.getIdentity(), version);
                final var script = runtime.nativeMigration(ref);
                if (script == null) {
                    throw new IllegalArgumentException("Install native MPS migration " + ref + ".");
                }
                scripts.put(ref, script);
            }
        }
        if (scripts.isEmpty()) {
            throw new IllegalArgumentException("No migration is installed for " + provider + " release " + from.version() + ".");
        }
        while (!scripts.isEmpty()) {
            final var ready = scripts.values().stream().filter(script -> ready(script, scripts)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Native MPS migration ordering is cyclic."));
            scripts.remove(ready.getReference());
            execute(ready, from);
        }
    }

    private static boolean ready(MigrationScript script, Map<MigrationScriptReference, MigrationScript> pending) {
        final var reference = script.getReference();
        return requirements(script).stream().noneMatch(pending::containsKey) && pending.keySet().stream().noneMatch(
                        other -> other.getLanguage().equals(reference.getLanguage()) && other.getFromVersion() < reference.getFromVersion());
    }

    private static List<MigrationScriptReference> requirements(MigrationScript script) {
        final var result = new ArrayList<MigrationScriptReference>();
        script.executeAfter().forEach(result::add);
        script.requiresData().forEach(result::add);
        return result;
    }

    private void execute(MigrationScript script, LanguageVersion from) {
        for (final var dependency : requirements(script)) {
            if (!completed.containsKey(dependency) && languageVersion(from, dependency.getLanguage().getQualifiedName()) <= dependency.getFromVersion()) {
                throw new IllegalArgumentException("Apply required native migration " + dependency + " first.");
            }
        }
        for (final var requirement : script.requiresData()) {
            if (!completed.containsKey(requirement)) {
                throw new IllegalArgumentException("Migration needs data from " + requirement + ". Upgrade from a revision before that step.");
            }
        }
        script.setDataCollector((module, dependency) -> completed.getOrDefault(dependency, Map.of()));
        try {
            final var data = new HashMap<SModule, SNode>();
            for (final SModule module : revision.revisionModules()) {
                if (!usesProvider(module)) {
                    continue;
                }
                final SNode result = script.execute(module);
                if (result != null) {
                    data.put(module, result);
                }
            }
            completed.put(script.getReference(), Map.copyOf(data));
        } finally {
            script.setDataCollector(null);
        }
    }

    private boolean usesProvider(SModule module) {
        return revision.metadata().values().stream().filter(info -> info.languages().containsKey(provider)).anyMatch(info -> revision.model(info.id()).getModule() == module);
    }

    private static int languageVersion(LanguageVersion release, String language) {
        return Integer.parseInt(release.dependencies().getOrDefault(language, "-1"));
    }
}
