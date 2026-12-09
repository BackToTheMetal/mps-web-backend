package org.mps.server.service;

import static org.mps.server.model.ValidationSupport.*;
import static org.mps.server.mps.NodeCodec.*;
import static org.mps.server.service.CheckoutSupport.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.annotation.PreDestroy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.IntStream;

import org.mps.server.model.BlockSnapshots;
import org.mps.server.model.BranchCheckout;
import org.mps.server.model.BranchKey;
import org.mps.server.model.ConflictException;
import org.mps.server.model.EditCommand;
import org.mps.server.model.EditKind;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.Manifest;
import org.mps.server.model.ModelEdit;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.Permission;
import org.mps.server.model.ProjectBatch;
import org.mps.server.model.ReceiptOperation;
import org.mps.server.model.RootData;
import org.mps.server.model.RootKey;
import org.mps.server.model.TargetRef;
import org.mps.server.model.WorkingCopyState;
import org.mps.server.mps.ModelTree;
import org.mps.server.mps.MpsRuntime;
import org.mps.server.mps.NodeEditing;
import org.mps.server.mps.RepositoryRevision;
import org.mps.server.repository.ModelStorageRepository;
import org.mps.server.rest.dto.BatchRequestDto;
import org.mps.server.rest.dto.BatchResultDto;
import org.mps.server.rest.dto.DiscardRequestDto;
import org.mps.server.rest.dto.ImportsRequestDto;
import org.mps.server.rest.dto.ModelBatchRequestDto;
import org.mps.server.rest.dto.NewModelRequestDto;
import org.mps.server.rest.dto.ProjectBatchDto;
import org.mps.server.rest.dto.ProjectEditsRequestDto;
import org.mps.server.rest.dto.StateDto;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class WorkingCopyServiceImpl implements WorkingCopyService {
    private static final int CACHED_BRANCHES = 64;

    private record EditRequest(
            String id,
            String epoch,
            long revision,
            String head,
            List<ModelEdit> edits,
            boolean allowRebase,
            String singleModel,
            @JsonInclude(JsonInclude.Include.NON_NULL) RequestedLanguage enableLanguage) {
    }

    private record RequestedLanguage(String provider, int version) {
    }

    private record Prepared(
            List<ModelEdit> accepted,
            Map<RootKey, RootData> roots) {
    }

    private record CachedDraft(
            BranchCheckout checkout,
            Manifest workingManifest,
            RepositoryRevision revision,
            Manifest headManifest) {
    }

    private static final class Slot {
        final ReentrantLock lock = new ReentrantLock();
        CachedDraft cached;
    }

    private final ModelStorageRepository store;
    private final MpsRuntime runtime;
    private final NodeEditing editing;
    private final BlockSnapshots blocks;
    private final AuthorizationService authorization;
    private final Slot[] cache = IntStream.range(0, CACHED_BRANCHES).mapToObj(i -> new Slot()).toArray(Slot[]::new);

    public WorkingCopyServiceImpl(ModelStorageRepository store, MpsRuntime runtime, NodeEditing editing, BlockSnapshots blocks) {
        this(store, runtime, editing, blocks, AuthorizationService.disabled(store));
    }

    @Autowired
    public WorkingCopyServiceImpl(ModelStorageRepository store, MpsRuntime runtime, NodeEditing editing, BlockSnapshots blocks,
            AuthorizationService authorization) {
        this.store = store;
        this.runtime = runtime;
        this.editing = editing;
        this.blocks = blocks;
        this.authorization = authorization;
    }

    @Override
    public BatchResultDto legacyEdit(String repo, String branch, BatchRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        final var key = new BranchKey(repoId, branch);
        final String defaultRef = store.requireRepository(repoId).defaultModelRef();
        final var edits = request.getEdits().stream().map(e -> new ModelEdit(defaultRef, DtoConverter.fromDto(e))).toList();
        final var command = new EditRequest(
                request.getId(), request.getEpoch(), request.getRevision(), request.getHead(), edits, Boolean.TRUE.equals(request.getAllowRebase()), defaultRef, null);
        final ProjectBatch batch = accept(key, command);
        final String modelId = batch.changes().isEmpty() ? store.readWorkingManifest(key).requireModel(defaultRef).id() : batch.changes().getFirst().model();
        return DtoConverter.toLegacyBatchDto(batch, modelId);
    }

    @Override
    public ProjectBatchDto editModel(String repo, String branch, String model, ModelBatchRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        final var key = new BranchKey(repoId, branch);
        final var edits = request.getEdits().stream().map(e -> new ModelEdit(model, DtoConverter.fromDto(e))).toList();
        final var enable = request.getEnableLanguage();
        if (enable != null && (enable.getVersion() == null || enable.getVersion() < 0)) {
            throw new InvalidInputException("A language release version of zero or greater is required.");
        }
        final var language = enable == null ? null : new RequestedLanguage(requiredText(enable.getProvider(), "Language provider", 200), enable.getVersion());
        final var command = new EditRequest(
                request.getId(), request.getEpoch(), request.getRevision(), request.getHead(), edits, Boolean.TRUE.equals(request.getAllowRebase()), model, language);
        return DtoConverter.toDto(accept(key, command));
    }

    @Override
    public ProjectBatchDto editProject(String repo, String branch, ProjectEditsRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        final var key = new BranchKey(repoId, branch);
        final var edits = request.getEdits().stream().map(e -> new ModelEdit(e.getModel(), DtoConverter.fromDto(e.getEdit()))).toList();
        final var command = new EditRequest(
                request.getId(), request.getEpoch(), request.getRevision(), request.getHead(), edits, Boolean.TRUE.equals(request.getAllowRebase()), null, null);
        return DtoConverter.toDto(accept(key, command));
    }

    private ProjectBatch accept(BranchKey key, EditRequest command) {
        if (command.enableLanguage() != null) {
            validateFirstRootEdit(command);
        }
        final String id = uuid(command.id(), "batch ID");
        final String fingerprint = fingerprint(command);
        final Slot slot = slot(key);
        slot.lock.lock();
        try {
            for (int attempt = 1; ; attempt++) {
                try {
                    return acceptCurrent(key, command, id, fingerprint, slot);
                } catch (ConflictException conflict) {
                    if (attempt >= 3 || !conflict.getMessage().contains("changed while saving")) {
                        throw conflict;
                    }
                }
            }
        } finally {
            slot.lock.unlock();
        }
    }

    private ProjectBatch acceptCurrent(BranchKey key, EditRequest command, String id, String fingerprint, Slot slot) {
        final var replayed = replay(store, key, ReceiptOperation.EDIT, id, fingerprint, ProjectBatch.class);
        if (replayed.isPresent()) {
            final ProjectBatch batch = replayed.get();
            if (command.enableLanguage() != null) {
                authorizeFirstRoot(key.repository(), batch.models().getFirst().id(), command.edits().getFirst().edit());
            }
            return batch;
        }
        final BranchCheckout draft = store.requireCheckout(key);
        expectEpoch(draft, command.epoch());
        expectHead(draft, command.head());
        final boolean stale = command.revision() != draft.state().revision();
        if (stale && !canRebase(draft, command)) {
            throw stale();
        }
        final var cached = open(slot, draft);
        if (command.singleModel() != null) {
            cached.workingManifest().requireModel(command.singleModel());
        }
        if (stale) {
            runtime.read(() -> {
                checkRoots(draft, cached.workingManifest(), cached.revision(), command);
                return null;
            });
        }
        try {
            if (authorization.enabled() && command.enableLanguage() == null) {
                authorizeEdits(key.repository(), cached.workingManifest(), cached.revision(), command);
            }
            final ModelInfo enabled = command.enableLanguage() == null ? null : firstRootLanguage(key.repository(), cached.workingManifest(), command);
            final Manifest editingManifest = enabled == null ? cached.workingManifest() : replaceModel(cached.workingManifest(), enabled);
            final var prepared = runtime.write(() -> {
                if (enabled != null) {
                    cached.revision().updateLanguages(enabled);
                }
                return apply(editingManifest, cached.revision(), command);
            });
            final var priorPayloads = prepared.roots().isEmpty() ? Map.<RootKey, Map<String, String>>of() : store.readWorkingBlockPayloads(key, prepared.roots().keySet());
            final var encoded = blocks.update(cached.workingManifest(), editingManifest.models(), prepared.roots(), priorPayloads);
            final var result = persist(draft, cached.headManifest(), encoded, enabled != null, prepared.accepted(), prepared.roots().keySet().stream().sorted().toList(),
                    enabled == null ? List.of() : List.of(enabled),
                    ReceiptOperation.EDIT, id, command.id(), fingerprint);
            slot.cached = new CachedDraft(result.checkout(), encoded.manifest(), cached.revision(), cached.headManifest());
            return result.batch();
        } catch (RuntimeException | Error failure) {
            invalidate(slot);
            throw failure;
        }
    }

    private static void validateFirstRootEdit(EditRequest command) {
        if (command.edits().size() != 1 || command.allowRebase() || command.head() == null || command.head().isBlank()) {
            throw new InvalidInputException("Enabling a language requires one root creation, the current head, and no rebasing.");
        }
        final EditCommand edit = command.edits().getFirst().edit();
        if (edit.kind() != EditKind.ADD || edit.parent() != null || edit.feature() != null || edit.before() != null || edit.tree() == null
                || edit.tree().concept() == null || edit.node() == null || !edit.node().equals(edit.tree().id())) {
            throw new InvalidInputException("Enabling a language requires an add edit with the same node ID on the edit and its root tree.");
        }
    }

    private void authorizeFirstRoot(String repoId, String modelId, EditCommand edit) {
        final var acl = authorization.forRepository(repoId);
        acl.requireModel(modelId, Permission.WRITE);
        acl.requireRoot(modelId, validFolder(edit.folder()), edit.node(), Permission.WRITE);
    }

    private ModelInfo firstRootLanguage(String repoId, Manifest manifest, EditRequest command) {
        final EditCommand edit = command.edits().getFirst().edit();
        final ModelInfo info = manifest.requireModel(command.singleModel());
        authorizeFirstRoot(repoId, info.id(), edit);
        if (!info.languages().isEmpty() || !manifest.roots(info.id()).isEmpty()) {
            throw new ConflictException("The model must be empty and have no languages before enabling a language on its first root.");
        }
        final RequestedLanguage language = command.enableLanguage();
        checkVersions(manifest, Map.of(language.provider(), language.version()));
        return runtime.read(() -> {
            final var concept = concept(edit.tree().concept());
            if (!concept.isValid() || !concept.isRootable()) {
                throw new InvalidInputException("Choose a concept that can be used as a model root.");
            }
            final ModelInfo enabled = info.withLanguage(language.provider(), runtime.version(language.provider(), language.version()));
            final var imports = new ArrayList<>(info.imports());
            imports.addAll(runtime.defaultImports(enabled));
            return enabled.withImports(imports);
        });
    }

    private static boolean canRebase(BranchCheckout draft, EditRequest command) {
        return command.allowRebase() && !command.edits().isEmpty() && command.revision() >= draft.publishedAt() && command.revision() <= draft.state().revision()
                && command.revision() >= draft.state().revision() - ModelStorageRepository.RETAINED_BATCHES
                && command.edits().stream().allMatch(e -> e.edit().kind() == EditKind.PROPERTY || e.edit().kind() == EditKind.FOLDER);
    }

    private void authorizeEdits(String repoId, Manifest manifest, RepositoryRevision view, EditRequest command) {
        final var acl = authorization.forRepository(repoId);
        runtime.read(() -> {
            for (final var requested : command.edits()) {
                final ModelInfo info = manifest.requireModel(requested.model());
                final EditCommand edit = requested.edit();
                if (edit.kind() == EditKind.ADD && edit.parent() == null) {
                    acl.requireRoot(info.id(), edit.folder(), edit.node(), Permission.WRITE);
                    continue;
                }
                if (edit.kind() == EditKind.ADD) {
                    final var parentRoot = ModelTree.require(view.model(info.id()), edit.parent()).getContainingRoot();
                    acl.requireRoot(info.id(), ModelTree.folder(parentRoot), id(parentRoot), Permission.WRITE);
                    continue;
                }
                final var node = ModelTree.require(view.model(info.id()), edit.node());
                final var sourceRoot = node.getContainingRoot();
                final String sourceFolder = ModelTree.folder(sourceRoot);
                acl.requireRoot(info.id(), sourceFolder, id(sourceRoot), Permission.WRITE);
                if (edit.kind() == EditKind.FOLDER) {
                    acl.requireRoot(info.id(), edit.folder(), id(sourceRoot), Permission.WRITE);
                } else if (edit.kind() == EditKind.MOVE) {
                    if (edit.parent() == null) {
                        acl.requireRoot(info.id(), edit.folder() == null ? sourceFolder : edit.folder(), id(sourceRoot), Permission.WRITE);
                    } else {
                        final var targetRoot = ModelTree.require(view.model(info.id()), edit.parent()).getContainingRoot();
                        acl.requireRoot(info.id(), ModelTree.folder(targetRoot), id(targetRoot), Permission.WRITE);
                    }
                }
            }
            return null;
        });
    }

    private Prepared apply(Manifest manifest, RepositoryRevision view, EditRequest command) {
        final var touched = new TreeSet<RootKey>();
        final var accepted = new ArrayList<ModelEdit>();
        final var models = manifest.models();
        for (final var requested : command.edits()) {
            final var info = manifest.requireModel(requested.model());
            final var model = view.model(info.id());
            final EditCommand edit = editing.normalize(model, info, normalizeTarget(info, models, requested.edit()));
            final var affected = affectedRoots(info.id(), view, edit);
            editing.validate(model, info, edit);
            if (ModelTree.apply(model, edit)) {
                accepted.add(new ModelEdit(info.id(), edit));
                touched.addAll(affected);
            }
        }
        final var roots = new TreeMap<RootKey, RootData>();
        for (final var rootKey : touched) {
            final var node = view.model(rootKey.model()).getNode(parseId(rootKey.node()));
            roots.put(rootKey, node == null || node.getParent() != null ? null : new RootData(ModelTree.capture(node), ModelTree.summary(node)));
        }
        return new Prepared(List.copyOf(accepted), roots);
    }

    private static EditCommand normalizeTarget(ModelInfo source, Map<String, ModelInfo> models, EditCommand edit) {
        final TargetRef target = edit.target();
        if (target == null || target.model() == null) {
            return edit;
        }
        final ModelInfo local = models.get(target.model());
        String reference = local == null ? target.model() : local.reference();
        if (source.reference().equals(reference)) {
            reference = null;
        }
        return new EditCommand(edit.kind(), edit.node(), edit.parent(), edit.feature(), edit.before(), edit.value(), new TargetRef(reference, target.node(), target.hint()),
                edit.tree(), edit.folder());
    }

    private static List<RootKey> affectedRoots(String modelId, RepositoryRevision view, EditCommand edit) {
        final var model = view.model(modelId);
        final var keys = new ArrayList<RootKey>();
        if (edit.kind() != EditKind.ADD) {
            keys.add(new RootKey(modelId, id(ModelTree.require(model, edit.node()).getContainingRoot())));
        }
        if (edit.kind() == EditKind.ADD || edit.kind() == EditKind.MOVE) {
            final String root = edit.parent() == null ? edit.node() : id(ModelTree.require(model, edit.parent()).getContainingRoot());
            keys.add(new RootKey(modelId, root));
        }
        return keys;
    }

    private void checkRoots(BranchCheckout draft, Manifest manifest, RepositoryRevision view, EditRequest command) {
        for (final var requested : command.edits()) {
            final var info = manifest.requireModel(requested.model());
            final var edit = requested.edit();
            final var node = view.model(info.id()).getNode(parseId(edit.node()));
            if (node == null || !editing.rootLocal(node, edit)) {
                throw stale();
            }
            final var root = new RootKey(info.id(), id(node.getContainingRoot()));
            if (draft.rootVersion(root) > command.revision()) {
                throw new ConflictException("Root " + root.node() + " changed. Refresh it before retrying.");
            }
        }
    }

    @Override
    public ProjectBatchDto createModel(String repo, String branch, NewModelRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.WRITE);
        final var key = new BranchKey(repoId, branch);
        final String id = uuid(request.getId(), "batch ID");
        final String fingerprint = fingerprint(request);
        final Slot slot = slot(key);
        slot.lock.lock();
        try {
            final var replayed = replay(store, key, ReceiptOperation.MODEL, id, fingerprint, ProjectBatch.class);
            if (replayed.isPresent()) {
                return DtoConverter.toDto(replayed.get());
            }
            final BranchCheckout draft = store.requireCheckout(key);
            expect(draft, request.getEpoch(), request.getRevision(), request.getHead());
            final Manifest workingManifest = store.readWorkingManifest(key);
            final String name = qualifiedName(request.getName(), "Model name");
            final String module = request.getModule() == null ? "main" : qualifiedName(request.getModule(), "Module name");
            final Map<String, Integer> languages = request.getLanguages() == null ? Map.of() : request.getLanguages();
            checkVersions(workingManifest, languages);
            final var imports = resolveImports(workingManifest, request.getImports() == null ? List.of() : request.getImports());
            final var model = runtime.read(() -> runtime.newModel(repoId, name, module, languages, imports));
            if (workingManifest.models().values().stream().anyMatch(existing -> existing.name().equals(name) && existing.module().equals(model.module()))) {
                throw new ConflictException("A model with this name already exists in the module.");
            }
            return DtoConverter.toDto(saveModel(slot, draft, workingManifest, model, request.getId(), id, fingerprint));
        } finally {
            slot.lock.unlock();
        }
    }

    @Override
    public ProjectBatchDto setImports(String repo, String branch, String model, ImportsRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        final var key = new BranchKey(repoId, branch);
        final String id = uuid(request.getId(), "batch ID");
        final String fingerprint = fingerprint(List.of(model, request));
        final Slot slot = slot(key);
        slot.lock.lock();
        try {
            final var replayed = replay(store, key, ReceiptOperation.MODEL, id, fingerprint, ProjectBatch.class);
            if (replayed.isPresent()) {
                return DtoConverter.toDto(replayed.get());
            }
            final BranchCheckout draft = store.requireCheckout(key);
            expect(draft, request.getEpoch(), request.getRevision(), request.getHead());
            final Manifest workingManifest = store.readWorkingManifest(key);
            final ModelInfo info = workingManifest.requireModel(model);
            authorization.requireModel(repoId, info.id(), Permission.WRITE);
            final var references = new ArrayList<>(resolveImports(workingManifest, request.getImports()));
            references.addAll(runtime.defaultImports(info));
            final var updated = info.withImports(references);
            return DtoConverter.toDto(saveModel(slot, draft, workingManifest, updated, request.getId(), id, fingerprint));
        } finally {
            slot.lock.unlock();
        }
    }

    private ProjectBatch saveModel(Slot slot, BranchCheckout draft, Manifest workingManifest, ModelInfo model, String resultId, String id, String fingerprint) {
        final var prior = workingManifest.models().get(model.id());
        final var encoded = new BlockSnapshots.Encoded(replaceModel(workingManifest, model), Map.of());
        final Manifest base = store.requireRevision(draft.key().repository(), draft.state().head()).manifest();
        final var result = persist(draft, base, encoded, true, List.of(), List.of(), model.equals(prior) ? List.of() : List.of(model), ReceiptOperation.MODEL, id, resultId, fingerprint);
        invalidate(slot);
        return result.batch();
    }

    private static Manifest replaceModel(Manifest manifest, ModelInfo model) {
        final var models = new TreeMap<>(manifest.models());
        models.put(model.id(), model);
        return new Manifest(models, manifest.roots());
    }

    private static List<String> resolveImports(Manifest manifest, List<String> input) {
        return input.stream().map(value -> {
            final var found = manifest.models().get(value);
            if (found != null) {
                return found.reference();
            }
            return persistence().asString(parseModelReference(value));
        }).toList();
    }

    private static void checkVersions(Manifest manifest, Map<String, Integer> requested) {
        manifest.models().values().forEach(model -> requested.forEach((provider, version) -> {
            final var existing = model.languages().get(provider);
            if (existing != null && existing.version() != version) {
                throw new ConflictException("Use " + provider + " release " + existing.version() + " on this branch or upgrade it first.");
            }
        }));
    }

    @Override
    public StateDto discard(String repo, String branch, DiscardRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.WRITE);
        final var key = new BranchKey(repoId, branch);
        final Slot slot = slot(key);
        slot.lock.lock();
        try {
            final String fingerprint = fingerprint(request);
            final var replayed = replay(store, key, ReceiptOperation.DISCARD, null, fingerprint, WorkingCopyState.class);
            if (replayed.isPresent()) {
                return DtoConverter.toDto(replayed.get());
            }
            final var before = store.requireCheckout(key);
            expect(before, request.getEpoch(), request.getRevision(), null);
            final var reset = clean(key, before.name(), before.sequence() + 1, before.state().head());
            store.discardWorkingChanges(before, reset, receipt(ReceiptOperation.DISCARD, null, fingerprint, reset.state()));
            invalidate(slot);
            return DtoConverter.toDto(reset.state());
        } finally {
            slot.lock.unlock();
        }
    }

    @Override
    public void invalidateBranch(BranchKey key) {
        final Slot slot = slot(key);
        slot.lock.lock();
        try {
            if (slot.cached != null && slot.cached.checkout().key().equals(key)) {
                invalidate(slot);
            }
        } finally {
            slot.lock.unlock();
        }
    }

    private record Saved(
            BranchCheckout checkout,
            ProjectBatch batch) {
    }

    private Saved persist(BranchCheckout before, Manifest base, BlockSnapshots.Encoded encoded, boolean modelsChanged, List<ModelEdit> edits, List<RootKey> roots,
            List<ModelInfo> models, ReceiptOperation operation, String id, String resultId, String fingerprint) {

        final boolean effective = !edits.isEmpty() || !models.isEmpty();
        final long revision = before.state().revision() + (effective ? 1 : 0);
        final int changedRoots = base.changedRoots(encoded.manifest()).size();
        final boolean dirty = changedRoots != 0 || !base.models().equals(encoded.manifest().models());
        final long pending = dirty ? before.state().pendingEdits() + edits.size() + models.size() : 0;
        final var state = new WorkingCopyState(before.state().epoch(), revision, before.state().head(), pending, changedRoots, false);
        final var versions = new HashMap<>(before.rootVersions());
        for (final var root : roots) {
            final var byModel = new HashMap<>(versions.getOrDefault(root.model(), Map.of()));
            byModel.put(root.node(), revision);
            versions.put(root.model(), byModel);
        }
        final var next = new BranchCheckout(before.key(), before.name(), before.sequence() + 1, state, Manifest.empty(), before.publishedAt(), versions);
        final var batch = new ProjectBatch(resultId, state, edits, roots, models);
        store.saveWorkingChanges(before, next, encoded, modelsChanged, receipt(operation, id, fingerprint, batch), effective ? batch : null);
        return new Saved(next, batch);
    }

    private Slot slot(BranchKey key) {
        return cache[Math.floorMod(key.hashCode(), cache.length)];
    }

    private CachedDraft open(Slot slot, BranchCheckout draft) {
        final var entry = slot.cached;
        if (entry != null && entry.checkout().key().equals(draft.key()) && entry.checkout().sequence() == draft.sequence() && entry.checkout().state().equals(draft.state())) {
            return entry;
        }
        invalidate(slot);
        final Manifest workingManifest = store.readWorkingManifest(draft.key());
        final Manifest headManifest = store.requireRevision(draft.key().repository(), draft.state().head()).manifest();
        final var roots = store.readAllWorkingRoots(draft.key());
        final var view = runtime.write(() -> runtime.restore(workingManifest.models(), roots));
        slot.cached = new CachedDraft(draft, workingManifest, view, headManifest);
        return slot.cached;
    }

    private void invalidate(Slot slot) {
        final var entry = slot.cached;
        slot.cached = null;
        if (entry != null) {
            runtime.write(() -> {
                entry.revision().close();
                return null;
            });
        }
    }

    @PreDestroy
    void close() {
        for (final Slot slot : cache) {
            slot.lock.lock();
            try {
                invalidate(slot);
            } finally {
                slot.lock.unlock();
            }
        }
    }
}
