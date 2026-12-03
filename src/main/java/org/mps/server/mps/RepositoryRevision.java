package org.mps.server.mps;

import static org.mps.server.mps.NodeCodec.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import jetbrains.mps.project.ModuleId;
import jetbrains.mps.project.Solution;
import jetbrains.mps.project.structure.modules.SolutionDescriptor;
import jetbrains.mps.smodel.FastNodeFinderManager;
import org.jetbrains.mps.openapi.model.SModel;
import org.jetbrains.mps.openapi.model.SModelId;
import org.jetbrains.mps.openapi.module.ModelAccess;
import org.jetbrains.mps.openapi.module.RepositoryAccess;
import org.jetbrains.mps.openapi.module.SModule;
import org.jetbrains.mps.openapi.module.SModuleId;
import org.jetbrains.mps.openapi.module.SRepository;
import org.jetbrains.mps.openapi.module.SRepositoryAttachListener;
import org.jetbrains.mps.openapi.module.SRepositoryListener;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.RootData;
import org.mps.server.model.RootKey;

/**
 * Isolated MPS {@link SRepository} representing one branch draft or historical commit,
 * delegating external library lookups to the parent {@link SRepository}.
 */
public final class RepositoryRevision implements SRepository, AutoCloseable {
    private final SRepository libraries;
    private final MpsRuntime runtime;
    private final Map<String, ModelInfo> metadata = new TreeMap<>();
    private final Map<String, Solution> modules = new TreeMap<>();
    private final Map<String, MemoryModel> models = new TreeMap<>();
    private final List<SRepositoryListener> listeners = new ArrayList<>();
    private boolean open;

    RepositoryRevision(MpsRuntime runtime, SRepository libraries) {
        this.runtime = runtime;
        this.libraries = libraries;
    }

    void open() {
        open = true;
    }

    public Map<String, ModelInfo> metadata() {
        return Collections.unmodifiableMap(new TreeMap<>(metadata));
    }

    public Map<String, MemoryModel> models() {
        return Collections.unmodifiableMap(new TreeMap<>(models));
    }

    public MemoryModel model(String id) {
        return models.get(id);
    }

    public List<SModule> revisionModules() {
        return List.copyOf(modules.values());
    }

    /**
     * Registers and attaches an in-memory {@link MemoryModel} and its module solution for {@code info}.
     */
    public void add(ModelInfo info) {
        if (metadata.containsKey(info.id())) {
            throw new IllegalArgumentException("Duplicate model ID " + info.id());
        }
        final var reference = parseModelReference(info.reference());
        final var module = modules.computeIfAbsent(info.module(), ignored -> {
            final var descriptor = new SolutionDescriptor();
            descriptor.setId((ModuleId) reference.getModuleReference().getModuleId());
            descriptor.setNamespace(reference.getModuleReference().getModuleName());
            final var solution = new Solution(descriptor, null);
            solution.attach(this);
            listeners.forEach(listener -> listener.moduleAdded(solution));
            return solution;
        });
        final var model = new MemoryModel(reference);
        FastNodeFinderManager.dispose(model);
        module.registerModel(model);
        models.put(info.id(), model);
        metadata.put(info.id(), info);
        runtime.attachMetadata(model, info);
    }

    public void updateLanguages(ModelInfo info) {
        metadata.put(info.id(), info);
        runtime.attachMetadata(model(info.id()), info);
    }

    /**
     * Snapshots every root across all models in this revision into immutable {@link RootData} entries.
     */
    public Map<RootKey, RootData> capture() {
        final var result = new TreeMap<RootKey, RootData>();
        models.forEach((model, tree) -> {
            for (final var root : tree.getRootNodes()) {
                result.put(new RootKey(model, id(root)), new RootData(ModelTree.capture(root), ModelTree.summary(root)));
            }
        });
        return result;
    }

    @Override
    public void close() {
        if (!open) {
            return;
        }
        List.copyOf(listeners).forEach(this::removeRepositoryListener);
        models.values().forEach(FastNodeFinderManager::dispose);
        modules.values().forEach(Solution::dispose);
        models.clear();
        metadata.clear();
        modules.clear();
        open = false;
        runtime.recycle(this);
    }

    @Override
    public SModule getModule(SModuleId id) {
        for (final var module : modules.values()) {
            if (module.getModuleId().equals(id)) {
                return module;
            }
        }
        return libraries.getModule(id);
    }

    @Override
    public SModel getModel(SModelId id) {
        for (final var model : models.values()) {
            if (model.getModelId().equals(id)) {
                return model;
            }
        }
        return libraries.getModel(id);
    }

    @Override
    public Iterable<SModule> getModules() {
        return revisionModules();
    }

    @Override
    public ModelAccess getModelAccess() {
        return libraries.getModelAccess();
    }

    @Override
    public SRepository getParent() {
        return libraries;
    }

    @Override
    public RepositoryAccess getRepositoryAccess() {
        return libraries.getRepositoryAccess();
    }

    @Override
    public void saveAll() {
    }

    @Override
    public void addRepositoryListener(SRepositoryListener listener) {
        listeners.add(listener);
        if (listener instanceof SRepositoryAttachListener lifecycle) {
            lifecycle.startListening(this);
        }
    }

    @Override
    public void removeRepositoryListener(SRepositoryListener listener) {
        if (listeners.remove(listener) && listener instanceof SRepositoryAttachListener lifecycle) {
            lifecycle.stopListening(this);
        }
    }
}
