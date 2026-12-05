package org.mps.server.service;

import static org.mps.server.model.ValidationSupport.*;

import jakarta.annotation.PreDestroy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

import org.mps.server.model.AstRoot;
import org.mps.server.model.BranchKey;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.Manifest;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.NotFoundException;
import org.mps.server.model.PageResult;
import org.mps.server.model.Permission;
import org.mps.server.model.RootKey;
import org.mps.server.mps.MemoryModel;
import org.mps.server.mps.MpsRuntime;
import org.mps.server.mps.NodeCodec;
import org.mps.server.mps.NodeEditing;
import org.mps.server.mps.RepositoryRevision;
import org.mps.server.repository.ModelStorageRepository;
import org.mps.server.rest.dto.FeedDto;
import org.mps.server.rest.dto.ModelInfoDto;
import org.mps.server.rest.dto.ModelSnapshotDto;
import org.mps.server.rest.dto.NodeDetailsDto;
import org.mps.server.rest.dto.PageRootSummaryDto;
import org.mps.server.rest.dto.ProjectFeedDto;
import org.mps.server.rest.dto.ProjectSnapshotDto;
import org.mps.server.rest.dto.RootDto;
import org.mps.server.rest.dto.SnapshotDto;
import org.mps.server.rest.dto.StateDto;
import org.mps.server.rest.dto.TargetChoiceDto;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ModelViewServiceImpl implements ModelViewService {
    private static final int IMMUTABLE_CACHE_CAPACITY = 4;

    private record CommitCacheKey(
            String repoId,
            String commitId) {
    }

    private record CachedRevision(
            Manifest manifest,
            RepositoryRevision view) {
    }

    private final ModelStorageRepository store;
    private final MpsRuntime runtime;
    private final NodeEditing editing;
    private final AuthorizationService authorization;
    private final ReentrantLock cacheLock = new ReentrantLock();
    private final Map<CommitCacheKey, CachedRevision> commitCache = new LinkedHashMap<>(16, 0.75f, true);

    public ModelViewServiceImpl(ModelStorageRepository store, MpsRuntime runtime, NodeEditing editing) {
        this(store, runtime, editing, AuthorizationService.disabled(store));
    }

    @Autowired
    public ModelViewServiceImpl(ModelStorageRepository store, MpsRuntime runtime, NodeEditing editing, AuthorizationService authorization) {
        this.store = store;
        this.runtime = runtime;
        this.editing = editing;
        this.authorization = authorization;
    }

    @Override
    public List<ModelInfoDto> branchModels(String repo, String branch) {
        final String repoId = uuid(repo, "repository ID");
        final String headId = store.requireCheckout(new BranchKey(repoId, branch)).state().head();
        return commitModels(repoId, headId);
    }

    @Override
    public ModelSnapshotDto branchModel(String repo, String branch, String model) {
        final String repoId = uuid(repo, "repository ID");
        final String headId = store.requireCheckout(new BranchKey(repoId, branch)).state().head();
        return commitModel(repoId, headId, model);
    }

    @Override
    public PageRootSummaryDto branchRoots(String repo, String branch, String model, int offset, int limit) {
        final String repoId = uuid(repo, "repository ID");
        final String headId = store.requireCheckout(new BranchKey(repoId, branch)).state().head();
        return commitRoots(repoId, headId, model, offset, limit);
    }

    @Override
    public RootDto branchRoot(String repo, String branch, String model, String root) {
        final String repoId = uuid(repo, "repository ID");
        final String headId = store.requireCheckout(new BranchKey(repoId, branch)).state().head();
        return commitRoot(repoId, headId, model, root);
    }

    @Override
    public NodeDetailsDto branchNode(String repo, String branch, String model, String node) {
        final String repoId = uuid(repo, "repository ID");
        final String headId = store.requireCheckout(new BranchKey(repoId, branch)).state().head();
        return commitNode(repoId, headId, model, node);
    }

    @Override
    public List<ModelInfoDto> commitModels(String repo, String commit) {
        final String repoId = uuid(repo, "repository ID");
        final var acl = authorization.forRepository(repoId);
        acl.requireRepository(Permission.READ);
        final String commitId = uuid(commit, "commit ID");
        return store.requireRevision(repoId, commitId).manifest().models().values().stream()
                .filter(m -> acl.canRead(m.id(), null, null))
                .map(DtoConverter::toDto)
                .toList();
    }

    @Override
    public ModelSnapshotDto commitModel(String repo, String commit, String model) {
        final String repoId = uuid(repo, "repository ID");
        final String commitId = uuid(commit, "commit ID");
        final Manifest manifest = store.requireRevision(repoId, commitId).manifest();
        final ModelInfo info = resolveModel(repoId, manifest, model);
        final var acl = authorization.forRepository(repoId);
        acl.requireModel(info.id(), Permission.READ);
        final Map<RootKey, AstRoot> roots = store.readRevisionModelRoots(repoId, commitId, info.id());
        final var visibleRoots = roots.entrySet().stream()
                .filter(e -> acl.canRead(info.id(), e.getValue().folder(), e.getKey().node()))
                .map(e -> DtoConverter.toDto(e.getValue()))
                .toList();
        return new ModelSnapshotDto(DtoConverter.toDto(info), visibleRoots);
    }

    @Override
    public PageRootSummaryDto commitRoots(String repo, String commit, String model, int offset, int limit) {
        final String repoId = uuid(repo, "repository ID");
        final String commitId = uuid(commit, "commit ID");
        final Manifest manifest = store.requireRevision(repoId, commitId).manifest();
        final ModelInfo info = resolveModel(repoId, manifest, model);
        final var acl = authorization.forRepository(repoId);
        acl.requireModel(info.id(), Permission.READ);
        final var visible = manifest.summaries(info.id()).stream()
                .filter(s -> acl.canRead(info.id(), s.folder(), s.id()))
                .toList();
        return DtoConverter.toRootPageDto(PageResult.slice(visible, offset, limit));
    }

    @Override
    public RootDto commitRoot(String repo, String commit, String model, String root) {
        final String repoId = uuid(repo, "repository ID");
        final String commitId = uuid(commit, "commit ID");
        final Manifest manifest = store.requireRevision(repoId, commitId).manifest();
        final ModelInfo info = resolveModel(repoId, manifest, model);
        final AstRoot data = store.readRevisionRoot(repoId, commitId, new RootKey(info.id(), root));
        authorization.requireRoot(repoId, info.id(), data.folder(), root, Permission.READ);
        return DtoConverter.toDto(data);
    }

    @Override
    public NodeDetailsDto commitNode(String repo, String commit, String model, String node) {
        final String repoId = uuid(repo, "repository ID");
        final String commitId = uuid(commit, "commit ID");
        return withImmutableCommit(repoId, commitId, (manifest, view) -> {
            final ModelInfo info = resolveModel(repoId, manifest, model);
            final MemoryModel selected = view.model(info.id());
            requireNode(selected, node, model == null);
            final var containingRoot = selected.getNode(NodeCodec.parseId(node)).getContainingRoot();
            final String rootId = NodeCodec.id(containingRoot);
            authorization.requireRoot(repoId, info.id(), org.mps.server.mps.ModelTree.folder(containingRoot), rootId, Permission.READ);
            return editing.details(selected, info, node);
        });
    }

    @Override
    public StateDto workingCopyStatus(String repo, String branch) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.READ);
        return DtoConverter.toDto(store.requireCheckout(new BranchKey(repoId, branch)).state());
    }

    @Override
    public SnapshotDto workingCopySnapshot(String repo, String branch) {
        final String repoId = uuid(repo, "repository ID");
        final var key = new BranchKey(repoId, branch);
        final var checkout = store.requireCheckout(key);
        final Manifest manifest = store.readWorkingManifest(key);
        final ModelInfo info = resolveModel(repoId, manifest, null);
        final var acl = authorization.forRepository(repoId);
        acl.requireModel(info.id(), Permission.READ);
        final Map<RootKey, AstRoot> roots = store.readWorkingModelRoots(key, info.id());
        final var visibleRoots = roots.entrySet().stream()
                .filter(e -> acl.canRead(info.id(), e.getValue().folder(), e.getKey().node()))
                .map(e -> DtoConverter.toDto(e.getValue()))
                .toList();
        return new SnapshotDto(info.reference(), DtoConverter.toDto(checkout.state()), visibleRoots);
    }

    @Override
    public ProjectSnapshotDto workingCopyProjectSnapshot(String repo, String branch) {
        final String repoId = uuid(repo, "repository ID");
        final var acl = authorization.forRepository(repoId);
        acl.requireRepository(Permission.READ);
        final var key = new BranchKey(repoId, branch);
        final var checkout = store.requireCheckout(key);
        final Manifest manifest = store.readWorkingManifest(key);
        final Map<RootKey, AstRoot> allRoots = store.readAllWorkingRoots(key);
        final var snapshots = manifest.models().values().stream()
                .filter(info -> acl.canRead(info.id(), null, null))
                .map(info -> {
                    runtime.requireCompatible(info);
                    final var modelRoots = allRoots.entrySet().stream()
                            .filter(e -> e.getKey().model().equals(info.id()))
                            .filter(e -> acl.canRead(info.id(), e.getValue().folder(), e.getKey().node()))
                            .map(e -> DtoConverter.toDto(e.getValue()))
                            .toList();
                    return new ModelSnapshotDto(DtoConverter.toDto(info), modelRoots);
                }).toList();
        return new ProjectSnapshotDto(DtoConverter.toDto(checkout.state()), snapshots);
    }

    @Override
    public FeedDto workingCopyChanges(String repo, String branch, String epoch, long since) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.READ);
        final var key = new BranchKey(repoId, branch);
        final Manifest manifest = store.readWorkingManifest(key);
        final ModelInfo info = resolveModel(repoId, manifest, null);
        final var feed = store.readChanges(key, epoch, since);
        return DtoConverter.toLegacyFeedDto(feed, info.id());
    }

    @Override
    public ProjectFeedDto workingCopyProjectChanges(String repo, String branch, String epoch, long since) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.READ);
        return DtoConverter.toDto(store.readChanges(new BranchKey(repoId, branch), epoch, since));
    }

    @Override
    public List<ModelInfoDto> workingCopyModels(String repo, String branch) {
        final String repoId = uuid(repo, "repository ID");
        final var acl = authorization.forRepository(repoId);
        acl.requireRepository(Permission.READ);
        final var key = new BranchKey(repoId, branch);
        store.requireCheckout(key);
        return store.readWorkingManifest(key).models().values().stream()
                .filter(m -> acl.canRead(m.id(), null, null))
                .map(DtoConverter::toDto)
                .toList();
    }

    @Override
    public ModelSnapshotDto workingCopyModel(String repo, String branch, String model) {
        final String repoId = uuid(repo, "repository ID");
        final var key = new BranchKey(repoId, branch);
        store.requireCheckout(key);
        final Manifest manifest = store.readWorkingManifest(key);
        final ModelInfo info = resolveModel(repoId, manifest, model);
        final var acl = authorization.forRepository(repoId);
        acl.requireModel(info.id(), Permission.READ);
        final Map<RootKey, AstRoot> roots = store.readWorkingModelRoots(key, info.id());
        final var visibleRoots = roots.entrySet().stream()
                .filter(e -> acl.canRead(info.id(), e.getValue().folder(), e.getKey().node()))
                .map(e -> DtoConverter.toDto(e.getValue()))
                .toList();
        return new ModelSnapshotDto(DtoConverter.toDto(info), visibleRoots);
    }

    @Override
    public PageRootSummaryDto workingCopyRoots(String repo, String branch, String model, int offset, int limit) {
        final String repoId = uuid(repo, "repository ID");
        final var key = new BranchKey(repoId, branch);
        store.requireCheckout(key);
        final Manifest manifest = store.readWorkingManifest(key);
        final ModelInfo info = resolveModel(repoId, manifest, model);
        final var acl = authorization.forRepository(repoId);
        acl.requireModel(info.id(), Permission.READ);
        final var visible = manifest.summaries(info.id()).stream()
                .filter(s -> acl.canRead(info.id(), s.folder(), s.id()))
                .toList();
        return DtoConverter.toRootPageDto(PageResult.slice(visible, offset, limit));
    }

    @Override
    public RootDto workingCopyRoot(String repo, String branch, String model, String root) {
        final String repoId = uuid(repo, "repository ID");
        final var key = new BranchKey(repoId, branch);
        store.requireCheckout(key);
        final Manifest manifest = store.readWorkingManifest(key);
        final ModelInfo info = resolveModel(repoId, manifest, model);
        final AstRoot data = store.readWorkingRoot(key, new RootKey(info.id(), root));
        authorization.requireRoot(repoId, info.id(), data.folder(), root, Permission.READ);
        return DtoConverter.toDto(data);
    }

    @Override
    public NodeDetailsDto workingCopyNode(String repo, String branch, String model, String node) {
        final String repoId = uuid(repo, "repository ID");
        final var key = new BranchKey(repoId, branch);
        store.requireCheckout(key);
        final Manifest manifest = store.readWorkingManifest(key);
        final ModelInfo info = resolveModel(repoId, manifest, model);
        final Map<RootKey, AstRoot> roots = store.readAllWorkingRoots(key);
        return applyTemporary(manifest, roots, view -> {
            final MemoryModel selected = view.model(info.id());
            requireNode(selected, node, model == null);
            final var containingRoot = selected.getNode(NodeCodec.parseId(node)).getContainingRoot();
            authorization.requireRoot(repoId, info.id(), org.mps.server.mps.ModelTree.folder(containingRoot), NodeCodec.id(containingRoot), Permission.READ);
            return editing.details(selected, info, node);
        });
    }

    @Override
    public List<TargetChoiceDto> workingCopyTargets(String repo, String branch, String model, String node, String ref, String query) {
        final String repoId = uuid(repo, "repository ID");
        final var key = new BranchKey(repoId, branch);
        store.requireCheckout(key);
        final Manifest manifest = store.readWorkingManifest(key);
        final ModelInfo info = resolveModel(repoId, manifest, model);
        final Map<RootKey, AstRoot> roots = store.readAllWorkingRoots(key);
        return applyTemporary(manifest, roots, view -> {
            final MemoryModel selected = view.model(info.id());
            requireNode(selected, node, model == null);
            final var containingRoot = selected.getNode(NodeCodec.parseId(node)).getContainingRoot();
            authorization.requireRoot(repoId, info.id(), org.mps.server.mps.ModelTree.folder(containingRoot), NodeCodec.id(containingRoot), Permission.READ);
            return editing.targets(selected, node, ref, query);
        });
    }

    private ModelInfo resolveModel(String repoId, Manifest manifest, String modelIdOrRef) {
        final String target = modelIdOrRef == null ? store.requireRepository(repoId).defaultModelRef() : modelIdOrRef;
        final ModelInfo info = manifest.requireModel(target);
        runtime.requireCompatible(info);
        return info;
    }

    private static void requireNode(MemoryModel model, String node, boolean legacy) {
        if (model.getNode(NodeCodec.parseId(node)) != null) {
            return;
        }
        if (legacy) {
            throw new InvalidInputException("Node " + node + " was not found in the draft.");
        }
        throw new NotFoundException("Node was not found in this revision.");
    }

    private <T> T applyTemporary(Manifest manifest, Map<RootKey, AstRoot> roots, Function<RepositoryRevision, T> action) {
        return runtime.write(() -> {
            try (final var view = runtime.restore(manifest.models(), roots)) {
                return action.apply(view);
            }
        });
    }

    @FunctionalInterface
    private interface CommitAction<T> {
        T apply(Manifest manifest, RepositoryRevision revision);
    }

    private <T> T withImmutableCommit(String repoId, String commitId, CommitAction<T> action) {
        final var key = new CommitCacheKey(repoId, commitId);
        cacheLock.lock();
        try {
            CachedRevision cached = commitCache.get(key);
            if (cached == null) {
                final Manifest manifest = store.requireRevision(repoId, commitId).manifest();
                final Map<RootKey, AstRoot> roots = store.readAllRevisionRoots(repoId, commitId);
                final RepositoryRevision view = runtime.write(() -> runtime.restore(manifest.models(), roots));
                cached = new CachedRevision(manifest, view);
                commitCache.put(key, cached);
                evictOverflow();
            }
            final CachedRevision target = cached;
            return runtime.read(() -> action.apply(target.manifest(), target.view()));
        } finally {
            cacheLock.unlock();
        }
    }

    private void evictOverflow() {
        while (commitCache.size() > IMMUTABLE_CACHE_CAPACITY) {
            final var eldest = commitCache.entrySet().iterator().next();
            commitCache.remove(eldest.getKey());
            final var view = eldest.getValue().view();
            runtime.write(() -> {
                view.close();
                return null;
            });
        }
    }

    @PreDestroy
    void close() {
        cacheLock.lock();
        try {
            final var views = commitCache.values().stream().map(CachedRevision::view).toList();
            commitCache.clear();
            if (!views.isEmpty()) {
                runtime.write(() -> {
                    views.forEach(RepositoryRevision::close);
                    return null;
                });
            }
        } finally {
            cacheLock.unlock();
        }
    }
}
