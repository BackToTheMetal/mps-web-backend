package org.mps.server.mps;

import static org.mps.server.mps.NodeCodec.*;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;

import jetbrains.mps.core.tool.environment.util.LogInitializer;
import jetbrains.mps.lang.migration.runtime.base.MigrationScript;
import jetbrains.mps.lang.migration.runtime.base.MigrationScriptReference;
import jetbrains.mps.project.AbstractModule;
import jetbrains.mps.project.Project;
import jetbrains.mps.smodel.MPSModuleRepository;
import jetbrains.mps.smodel.language.LanguageRegistry;
import jetbrains.mps.smodel.language.LanguageRuntime;
import jetbrains.mps.tool.environment.EnvironmentConfig;
import jetbrains.mps.tool.environment.MpsEnvironment;
import org.jetbrains.mps.openapi.language.SConcept;
import org.jetbrains.mps.openapi.model.SModel;
import org.jetbrains.mps.openapi.module.SRepository;
import org.mps.server.config.ServerProperties;
import org.mps.server.model.AstRoot;
import org.mps.server.model.ConflictException;
import org.mps.server.model.JsonCodec;
import org.mps.server.model.LanguageVersion;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.RootKey;
import org.mps.server.rest.dto.FeatureDto;
import org.mps.server.rest.dto.LanguageReleaseDto;
import org.mps.server.rest.dto.LanguageVersionDto;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Manages the embedded JetBrains MPS environment, loaded {@link LanguageProvider} plugins, and pooled {@link RepositoryRevision} instances.
 */
@Component
public class MpsRuntime implements AutoCloseable {
    public static final String VERSION = "2026.1.2";
    private static final String BUILD = "261.27258.1085";

    private record Installed(
            LanguageProvider provider,
            List<LanguageRuntime> languages,
            Map<Integer, LanguageVersion> releases,
            List<String> imports) {
    }

    private record Outcome<T>(
            T value,
            RuntimeException error) {
        T unwrap() {
            if (error != null) {
                throw error;
            }
            return value;
        }
    }

    private final MpsEnvironment environment;
    private final SRepository libraries;
    private final LanguageRegistry registry;
    private final URLClassLoader pluginLoader;
    private final List<Project> projects = new ArrayList<>();
    private final Map<String, Installed> providers = new TreeMap<>();
    private final ArrayDeque<RepositoryRevision> availableViews = new ArrayDeque<>();

    public MpsRuntime(ServerProperties config, ObjectProvider<LanguageProvider> builtInProviders) throws Exception {
        verifySdk();
        LogInitializer.init();
        pluginLoader = pluginLoader(config.pluginDirectory());
        final var supplied = new ArrayList<LanguageProvider>();
        builtInProviders.orderedStream().forEach(supplied::add);
        ServiceLoader.load(LanguageProvider.class, pluginLoader).forEach(supplied::add);
        final var envConfig = EnvironmentConfig.emptyConfig().withBootstrapLibraries().withCorePlugin().withJavaPlugin();
        final String mpsHome = System.getProperty("idea.home.path");
        supplied.forEach(plugin -> plugin.mpsPlugins().forEach((dir, id) -> envConfig.addPlugin(Path.of(mpsHome, "plugins", dir).toString(), id)));
        environment = new MpsEnvironment(envConfig);
        environment.init();
        final var platform = environment.getPlatform();
        libraries = Objects.requireNonNull(platform.findComponent(MPSModuleRepository.class));
        registry = Objects.requireNonNull(platform.findComponent(LanguageRegistry.class));
        try {
            for (final var plugin : supplied) {
                if (plugin.project() != null) {
                    final var path = plugin.project().toAbsolutePath().normalize();
                    if (!Files.isRegularFile(path.resolve(".mps/modules.xml"))) {
                        throw new IllegalArgumentException("MPS project is missing .mps/modules.xml: " + path);
                    }
                    projects.add(environment.openProject(path.toFile()));
                }
            }
            write(() -> {
                supplied.forEach(this::install);
                return null;
            });
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private static void verifySdk() throws IOException {
        final String home = System.getProperty("idea.home.path");
        if (home == null || home.isBlank()) {
            throw new IllegalArgumentException("Launch with idea.home.path pointing to the pinned MPS SDK.");
        }
        final Path sdk = Path.of(home);
        final Path rootInfo = sdk.resolve("product-info.json");
        final Path productInfo = Files.isRegularFile(rootInfo) ? rootInfo : sdk.resolve("Resources/product-info.json");
        try (final var reader = Files.newBufferedReader(productInfo)) {
            final JsonNode product = JsonCodec.MAPPER.readTree(reader);
            final String version = product.path("version").asText();
            final String buildNumber = product.path("buildNumber").asText();
            if (!VERSION.equals(version) || !BUILD.equals(buildNumber)) {
                throw new IllegalArgumentException("Use JetBrains MPS " + VERSION + ", build " + BUILD + ".");
            }
        }
    }

    private static URLClassLoader pluginLoader(String directory) throws IOException {
        final var urls = new ArrayList<URL>();
        if (directory != null && !directory.isBlank()) {
            try (final var paths = Files.list(Path.of(directory))) {
                for (final Path jar : paths.filter(path -> path.toString().endsWith(".jar")).sorted().toList()) {
                    urls.add(jar.toUri().toURL());
                }
            }
        }
        return new URLClassLoader(urls.toArray(URL[]::new), LanguageProvider.class.getClassLoader());
    }

    private void install(LanguageProvider provider) {
        if (providers.containsKey(provider.id())) {
            throw new IllegalArgumentException("Duplicate provider " + provider.id());
        }
        final var languages = provider.languages().stream().sorted().map(name -> {
            final var language = registry.getLanguage(name);
            if (language == null) {
                throw new IllegalStateException("Could not load compiled MPS language " + name);
            }
            return language;
        }).toList();
        final var defaults = new TreeMap<String, String>();
        defaults.put("mps.sdk", BUILD);
        for (final var language : languages) {
            defaults.put(language.getNamespace(), Integer.toString(language.getVersion()));
            if (language.getIdentity().getSourceModule() instanceof AbstractModule nativeModule) {
                final var descriptor = nativeModule.getModuleDescriptor();
                descriptor.getLanguageVersions().forEach((used, version) -> defaults.putIfAbsent(used.getQualifiedName(), version.toString()));
                descriptor.getDependencyVersions().forEach((used, version) -> defaults.putIfAbsent(used.getModuleName() + ":module", version.toString()));
            }
        }
        final var releases = new TreeMap<Integer, LanguageVersion>();
        provider.releases().forEach((version, dependencies) -> {
            final var lock = new TreeMap<>(defaults);
            lock.putAll(dependencies);
            lock.put("mps.sdk", BUILD);
            releases.put(version, new LanguageVersion(version, lock));
        });
        if (languages.isEmpty() || releases.isEmpty()) {
            throw new IllegalArgumentException("Provider requires languages and releases.");
        }
        final var imports = provider.importedModels().stream().map(name -> persistence().asString(libraryModel(name).getReference())).toList();
        provider.initialize(this::libraryModel);
        providers.put(provider.id(), new Installed(provider, languages, releases, imports));
    }

    private SModel libraryModel(String name) {
        for (final var module : libraries.getModules()) {
            for (final var model : module.getModels()) {
                if (name.equals(model.getName().getValue())) {
                    return model;
                }
            }
        }
        throw new IllegalArgumentException("Could not find installed MPS model " + name);
    }

    /**
     * Executes {@code operation} inside an MPS model read action and propagates runtime failures.
     */
    public <T> T read(Supplier<T> operation) {
        return libraries.getModelAccess().computeReadAction(() -> outcome(operation)).unwrap();
    }

    /**
     * Executes {@code operation} inside an MPS model write action and propagates runtime failures.
     */
    public <T> T write(Supplier<T> operation) {
        return libraries.getModelAccess().computeWriteAction(() -> outcome(operation)).unwrap();
    }

    private static <T> Outcome<T> outcome(Supplier<T> operation) {
        try {
            return new Outcome<>(operation.get(), null);
        } catch (RuntimeException failure) {
            return new Outcome<>(null, failure);
        }
    }

    /**
     * Opens a {@link RepositoryRevision} populated with the given model metadata and root ASTs inside a write action.
     */
    public RepositoryRevision restore(Map<String, ModelInfo> models, Map<RootKey, AstRoot> roots) {
        libraries.getModelAccess().checkWriteAccess();
        final var idle = availableViews.pollFirst();
        final var candidate = idle == null ? new RepositoryRevision(this, libraries) : idle;
        candidate.open();
        try {
            models.values().forEach(candidate::add);
            roots.forEach((key, root) -> ModelTree.load(candidate.model(key.model()), root));
            return candidate;
        } catch (RuntimeException | Error failure) {
            candidate.close();
            throw failure;
        }
    }

    void recycle(RepositoryRevision revision) {
        libraries.getModelAccess().checkWriteAccess();
        availableViews.addFirst(revision);
    }

    public List<LanguageReleaseDto> releases() {
        return read(() -> providers.values().stream().flatMap(installed -> installed.releases().values().stream().map(version -> {
            final List<FeatureDto> roots = concepts(List.of(installed)).stream().filter(SConcept::isRootable).map(NodeCodec::featureDto).toList();
            return new LanguageReleaseDto(installed.provider().id(), new LanguageVersionDto(version.version(), version.dependencies()), roots);
        })).toList());
    }

    /**
     * Creates metadata and a pinned language-release lock for a new MPS model in a repository.
     */
    public ModelInfo newModel(String repository, String name, String moduleName, Map<String, Integer> requested, List<String> imports) {
        final String id = UUID.randomUUID().toString();
        final String moduleId = UUID.nameUUIDFromBytes((repository + ":" + moduleName).getBytes(StandardCharsets.UTF_8)).toString();
        final String namespace = "mps." + repository.replace('-', '_') + "." + moduleName;
        final var module = persistence().createModuleReference(persistence().createModuleId(moduleId), namespace);
        final var ref = persistence().createModelReference(module, persistence().createModelId("r:" + id), name);
        final var locks = new TreeMap<String, LanguageVersion>();
        final var dependencies = new ArrayList<>(imports);
        requested.forEach((provider, version) -> {
            final var installed = requireProvider(provider);
            locks.put(provider, version(provider, version));
            dependencies.addAll(installed.imports());
        });
        return new ModelInfo(id, persistence().asString(ref), persistence().asString(module), name, dependencies, locks);
    }

    public LanguageVersion version(String provider, int version) {
        final var release = requireProvider(provider).releases().get(version);
        if (release == null) {
            throw new ConflictException("Install " + provider + " release " + version + " and retry.");
        }
        return release;
    }

    public int currentVersion(String provider) {
        return requireProvider(provider).releases().keySet().stream().mapToInt(Integer::intValue).max().orElseThrow();
    }

    private Installed requireProvider(String id) {
        final var result = providers.get(id);
        if (result == null) {
            throw new ConflictException("Install the " + id + " language provider and retry.");
        }
        return result;
    }

    public LanguageProvider provider(String id) {
        return requireProvider(id).provider();
    }

    public List<LanguageRuntime> nativeLanguages(String id) {
        return requireProvider(id).languages();
    }

    public MigrationScript nativeMigration(MigrationScriptReference reference) {
        return MigrationScriptReference.resolve(registry, reference);
    }

    public List<String> defaultImports(ModelInfo model) {
        return model.languages().keySet().stream().flatMap(id -> requireProvider(id).imports().stream()).distinct().toList();
    }

    public void requireCompatible(ModelInfo info) {
        info.languages().forEach((id, version) -> {
            if (!version.equals(version(id, version.version()))) {
                throw new ConflictException("Model " + info.name() + " requires " + id + " release " + version.version()
                                + " with dependency versions " + version.dependencies() + ". Open it with matching artifacts.");
            }
        });
    }

    void attachMetadata(MemoryModel model, ModelInfo info) {
        requireCompatible(info);
        for (final String reference : info.imports()) {
            model.addModelImport(parseModelReference(reference));
        }
        info.languages().forEach((id, version) -> {
            for (final var language : requireProvider(id).languages()) {
                final var identity = language.getIdentity();
                final int languageVersion = Integer.parseInt(version.dependencies().get(language.getNamespace()));
                model.addLanguage(identity);
                model.getSModel().setLanguageImportVersion(identity, languageVersion);
            }
        });
    }

    public List<SConcept> concepts(ModelInfo model) {
        return concepts(model.languages().keySet().stream().map(this::requireProvider).toList());
    }

    public boolean ownsConcept(ModelInfo model, SConcept concept) {
        return model.languages().keySet().stream().map(this::requireProvider).flatMap(installed -> installed.languages().stream())
                .anyMatch(language -> language.getIdentity().equals(concept.getLanguage()));
    }

    private static List<SConcept> concepts(List<Installed> providers) {
        final var result = new ArrayList<SConcept>();
        for (final var installed : providers) {
            for (final var language : installed.languages()) {
                for (final var concept : language.getConcepts()) {
                    if (concept instanceof SConcept valid && !valid.isAbstract()) {
                        result.add(valid);
                    }
                }
            }
        }
        return result.stream().sorted(Comparator.comparing(SConcept::getName).thenComparing(SConcept::getQualifiedName)).toList();
    }

    @Override
    public void close() {
        projects.reversed().forEach(environment::closeProject);
        environment.dispose();
        try {
            pluginLoader.close();
        } catch (IOException failure) {
            throw new IllegalStateException("Could not close the language plugin class loader.", failure);
        }
    }
}
