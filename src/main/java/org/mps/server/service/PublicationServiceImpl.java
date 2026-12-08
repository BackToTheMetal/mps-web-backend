package org.mps.server.service;

import static org.mps.server.model.ValidationSupport.*;
import static org.mps.server.service.CheckoutSupport.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.mps.server.model.AstNode;
import org.mps.server.model.AstRoot;
import org.mps.server.model.BlockSnapshots;
import org.mps.server.model.BranchCheckout;
import org.mps.server.model.BranchKey;
import org.mps.server.model.CommitInfo;
import org.mps.server.model.ConflictException;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.Manifest;
import org.mps.server.model.MergeConflict;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.NotFoundException;
import org.mps.server.model.Permission;
import org.mps.server.model.ProjectBatch;
import org.mps.server.model.ReceiptOperation;
import org.mps.server.model.RootData;
import org.mps.server.model.RootKey;
import org.mps.server.model.ValidationException;
import org.mps.server.model.WorkingCopyState;
import org.mps.server.mps.CandidateValidator;
import org.mps.server.mps.LanguageUpgrades;
import org.mps.server.mps.MpsRuntime;
import org.mps.server.repository.DoltModelStorageRepository;
import org.mps.server.repository.ModelStorageRepository;
import org.mps.server.rest.dto.CommitRequestDto;
import org.mps.server.rest.dto.MergeRequestDto;
import org.mps.server.rest.dto.MergedDto;
import org.mps.server.rest.dto.PublishedDto;
import org.mps.server.rest.dto.RootKeyDto;
import org.mps.server.rest.dto.UpgradePreviewDto;
import org.mps.server.rest.dto.UpgradeRequestDto;
import org.mps.server.rest.dto.UpgradeResultDto;
import org.mps.server.rest.dto.UpgradeStepDto;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class PublicationServiceImpl implements PublicationService {
    private record CommitReceiptPayload(
            CommitInfo commit,
            WorkingCopyState state) {
    }

    private record UpgradeReceiptPayload(
            CommitInfo commit,
            WorkingCopyState state,
            List<LanguageUpgrades.Step> steps,
            List<String> models) {
    }

    private record UpgradePlan(
            BlockSnapshots.Encoded encoded,
            List<LanguageUpgrades.Step> steps,
            List<String> models,
            int changedRoots) {
    }

    private final ModelStorageRepository store;
    private final CandidateValidator validator;
    private final MpsRuntime runtime;
    private final LanguageUpgrades upgrades;
    private final BlockSnapshots blocks;
    private final WorkingCopyService workingCopies;
    private final AuthorizationService authorization;

    public PublicationServiceImpl(ModelStorageRepository store, CandidateValidator validator, MpsRuntime runtime, LanguageUpgrades upgrades, BlockSnapshots blocks,
            WorkingCopyService workingCopies) {
        this(store, validator, runtime, upgrades, blocks, workingCopies, AuthorizationService.disabled(store));
    }

    @Autowired
    public PublicationServiceImpl(ModelStorageRepository store, CandidateValidator validator, MpsRuntime runtime, LanguageUpgrades upgrades, BlockSnapshots blocks,
            WorkingCopyService workingCopies, AuthorizationService authorization) {
        this.store = store;
        this.validator = validator;
        this.runtime = runtime;
        this.upgrades = upgrades;
        this.blocks = blocks;
        this.workingCopies = workingCopies;
        this.authorization = authorization;
    }

    private record CommitPlan(
            int commitEdits,
            long remainingPendingEdits,
            int remainingChangedRoots,
            ModelStorageRepository.PartialCommit partialCommit) {
    }

    @Override
    public PublishedDto commit(String repo, String branch, CommitRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        final var key = new BranchKey(repoId, branch);
        final String id = request.getRequestId() == null ? null : uuid(request.getRequestId(), "request ID");
        final String fingerprint = fingerprint(request);

        final var replayed = replay(store, key, ReceiptOperation.COMMIT, id, fingerprint, CommitReceiptPayload.class);
        if (replayed.isPresent()) {
            return new PublishedDto(DtoConverter.toDto(replayed.get().commit()), DtoConverter.toDto(replayed.get().state()));
        }

        final var copy = store.requireCheckout(key);
        expect(copy, request.getEpoch(), request.getRevision(), request.getHead());
        if (copy.state().pendingEdits() == 0) {
            throw new ConflictException("There are no pending changes to commit.");
        }

        final List<String> requestedModels = request.getModels() == null ? List.of() : request.getModels();
        final List<RootKeyDto> requestedRoots = request.getRoots() == null ? List.of() : request.getRoots();
        final CommitPlan plan = requestedModels.isEmpty() && requestedRoots.isEmpty()
                ? prepareFullCommit(key, copy)
                : prepareSelectiveCommit(key, copy, requestedModels, requestedRoots);

        final CommitInfo commit = newCommit(request.getMessage().strip(), plan.commitEdits(), List.of(copy.state().head()));
        final BranchCheckout next = published(copy, commit.id(), plan.remainingPendingEdits(), plan.remainingChangedRoots());
        final var payload = new CommitReceiptPayload(commit, next.state());
        final var feed = new ProjectBatch(null, next.state(), List.of(), List.of(), List.of());

        try {
            store.commitWorkingCopy(copy, next, commit, receipt(ReceiptOperation.COMMIT, id, fingerprint, payload), feed, plan.partialCommit());
            workingCopies.invalidateBranch(key);
            return new PublishedDto(DtoConverter.toDto(commit), DtoConverter.toDto(next.state()));
        } catch (ConflictException conflict) {
            final var retryReplay = replay(store, key, ReceiptOperation.COMMIT, id, fingerprint, CommitReceiptPayload.class);
            if (retryReplay.isPresent()) {
                return new PublishedDto(DtoConverter.toDto(retryReplay.get().commit()), DtoConverter.toDto(retryReplay.get().state()));
            }
            throw conflict;
        }
    }

    private CommitPlan prepareFullCommit(BranchKey key, BranchCheckout copy) {
        final Manifest workingManifest = store.readWorkingManifest(key);
        if (authorization.enabled()) {
            final var acl = authorization.forRepository(key.repository());
            final Manifest headManifest = store.requireRevision(key.repository(), copy.state().head()).manifest();
            for (final RootKey rootKey : headManifest.changedRoots(workingManifest)) {
                final var workingRoot = workingManifest.root(rootKey);
                final var headRoot = headManifest.root(rootKey);
                final String folder = workingRoot != null ? workingRoot.summary().folder() : headRoot.summary().folder();
                acl.requireRoot(rootKey.model(), folder, rootKey.node(), Permission.WRITE);
            }
            for (final String modelId : workingManifest.models().keySet()) {
                if (!Objects.equals(workingManifest.models().get(modelId), headManifest.models().get(modelId))) {
                    acl.requireModel(modelId, Permission.WRITE);
                }
            }
            acl.requireRepository(Permission.WRITE);
        }
        final Map<RootKey, AstRoot> roots = store.readAllWorkingRoots(key);
        validateCandidate(workingManifest.models(), roots);
        return new CommitPlan(Math.toIntExact(copy.state().pendingEdits()), 0, 0, null);
    }

    private CommitPlan prepareSelectiveCommit(BranchKey key, BranchCheckout copy, List<String> requestedModels, List<RootKeyDto> requestedRoots) {
        final String headId = copy.state().head();
        final Manifest headManifest = store.requireRevision(key.repository(), headId).manifest();
        final Manifest workingManifest = store.readWorkingManifest(key);

        final Set<String> selectedModelIds = resolveSelectedModels(requestedModels, workingManifest, headManifest);
        final Set<RootKey> selectedRoots = resolveSelectedRoots(requestedRoots, workingManifest, headManifest);
        final var candidateModels = new TreeMap<>(headManifest.models());
        final var committedRootKeys = new TreeSet<>(selectedRoots);

        for (final String modelId : selectedModelIds) {
            final ModelInfo workingModel = workingManifest.models().get(modelId);
            if (workingModel == null) {
                candidateModels.remove(modelId);
            } else {
                candidateModels.put(modelId, workingModel);
            }
            headManifest.roots(modelId).keySet().forEach(rootId -> committedRootKeys.add(new RootKey(modelId, rootId)));
            workingManifest.roots(modelId).keySet().forEach(rootId -> committedRootKeys.add(new RootKey(modelId, rootId)));
        }
        for (final RootKey rootKey : selectedRoots) {
            if (!candidateModels.containsKey(rootKey.model()) && workingManifest.models().containsKey(rootKey.model())) {
                candidateModels.put(rootKey.model(), workingManifest.models().get(rootKey.model()));
            }
        }

        final Manifest candidateManifest = buildCandidateManifest(headManifest, workingManifest, candidateModels, committedRootKeys);
        final Set<RootKey> committedDiffRoots = headManifest.changedRoots(candidateManifest);
        final int committedModelChanges = changedModelCount(headManifest.models(), candidateManifest.models());
        if (committedDiffRoots.isEmpty() && committedModelChanges == 0) {
            throw new ConflictException("The selected models or roots have no pending changes to commit.");
        }
        if (authorization.enabled()) {
            final var acl = authorization.forRepository(key.repository());
            for (final RootKey rootKey : committedDiffRoots) {
                final var workingRoot = workingManifest.root(rootKey);
                final var headRoot = headManifest.root(rootKey);
                final String folder = workingRoot != null ? workingRoot.summary().folder() : headRoot.summary().folder();
                acl.requireRoot(rootKey.model(), folder, rootKey.node(), Permission.WRITE);
            }
            for (final String modelId : selectedModelIds) {
                acl.requireModel(modelId, Permission.WRITE);
            }
        }

        final Set<RootKey> remainingDiffRoots = candidateManifest.changedRoots(workingManifest);
        final int remainingModelChanges = changedModelCount(candidateManifest.models(), workingManifest.models());
        final boolean partial = !remainingDiffRoots.isEmpty() || remainingModelChanges != 0;

        final Map<RootKey, AstRoot> workingRoots = store.readAllWorkingRoots(key);
        if (!partial) {
            validateCandidate(candidateManifest.models(), workingRoots);
            return new CommitPlan(Math.toIntExact(copy.state().pendingEdits()), 0, 0, null);
        }

        final Map<RootKey, AstRoot> headRoots = store.readAllRevisionRoots(key.repository(), headId);
        final var candidateRoots = new TreeMap<RootKey, AstRoot>();
        for (final RootKey rootKey : candidateManifest.keys()) {
            final AstRoot root = committedRootKeys.contains(rootKey) ? workingRoots.get(rootKey) : headRoots.get(rootKey);
            if (root == null) {
                throw new IllegalStateException("Missing root payload while preparing selective commit: " + rootKey);
            }
            candidateRoots.put(rootKey, root);
        }
        validateCandidate(candidateManifest.models(), candidateRoots);

        final var headPayloadKeys = new TreeSet<RootKey>();
        final var workingPayloadKeys = new TreeSet<RootKey>();
        for (final RootKey rootKey : remainingDiffRoots) {
            if (candidateManifest.root(rootKey) != null) {
                headPayloadKeys.add(rootKey);
            }
            if (workingManifest.root(rootKey) != null) {
                workingPayloadKeys.add(rootKey);
            }
        }
        final Map<RootKey, Map<String, String>> headPayloads = store.readRevisionBlockPayloads(key.repository(), headId, headPayloadKeys);
        final Map<RootKey, Map<String, String>> workingPayloads = store.readWorkingBlockPayloads(key, workingPayloadKeys);

        final BlockSnapshots.Encoded toCandidate = BlockSnapshots.diff(workingManifest, candidateManifest, headPayloads);
        final BlockSnapshots.Encoded toWorking = BlockSnapshots.diff(candidateManifest, workingManifest, workingPayloads);
        final boolean commitModelsChanged = !workingManifest.models().equals(candidateManifest.models());
        final boolean restoreModelsChanged = !candidateManifest.models().equals(workingManifest.models());

        final int commitEdits = Math.max(1, committedDiffRoots.size() + committedModelChanges);
        final long remainingPending = Math.max(1L, (long) remainingDiffRoots.size() + remainingModelChanges);
        final var partialCommit = new ModelStorageRepository.PartialCommit(toCandidate, commitModelsChanged, toWorking, restoreModelsChanged);
        return new CommitPlan(commitEdits, remainingPending, remainingDiffRoots.size(), partialCommit);
    }

    private void validateCandidate(Map<String, ModelInfo> models, Map<RootKey, AstRoot> roots) {
        final var diagnostics = runtime.write(() -> {
            try (final var view = runtime.restore(models, roots)) {
                return validator.validate(view);
            }
        });
        if (!diagnostics.isEmpty()) {
            throw new ValidationException(diagnostics);
        }
    }

    private static Manifest buildCandidateManifest(Manifest headManifest, Manifest workingManifest, Map<String, ModelInfo> candidateModels,
            Set<RootKey> committedRootKeys) {
        final var roots = BlockSnapshots.mutableRoots(headManifest);
        headManifest.models().keySet().stream().filter(id -> !candidateModels.containsKey(id)).forEach(roots::remove);
        for (final RootKey rootKey : committedRootKeys) {
            if (!candidateModels.containsKey(rootKey.model())) {
                continue;
            }
            final Manifest.RootBlocks workingRoot = workingManifest.root(rootKey);
            if (workingRoot == null) {
                final var byModel = roots.get(rootKey.model());
                if (byModel != null) {
                    byModel.remove(rootKey.node());
                }
            } else {
                roots.computeIfAbsent(rootKey.model(), ignored -> new TreeMap<>()).put(rootKey.node(), workingRoot);
            }
        }
        return new Manifest(candidateModels, roots);
    }

    private static Set<String> resolveSelectedModels(List<String> requestedModels, Manifest workingManifest, Manifest headManifest) {
        final var ids = new TreeSet<String>();
        for (final String model : requestedModels) {
            ids.add(resolveModelId(model, workingManifest, headManifest));
        }
        return ids;
    }

    private static Set<RootKey> resolveSelectedRoots(List<RootKeyDto> requestedRoots, Manifest workingManifest, Manifest headManifest) {
        final var keys = new TreeSet<RootKey>();
        for (final RootKeyDto entry : requestedRoots) {
            if (entry == null) {
                throw new InvalidInputException("Root key is required.");
            }
            final String modelId = resolveModelId(entry.getModel(), workingManifest, headManifest);
            final String rootId = requiredText(entry.getNode(), "Root node ID", 200);
            final var rootKey = new RootKey(modelId, rootId);
            if (workingManifest.root(rootKey) == null && headManifest.root(rootKey) == null) {
                throw new NotFoundException("Root was not found in this branch.");
            }
            keys.add(rootKey);
        }
        return keys;
    }

    private static String resolveModelId(String input, Manifest workingManifest, Manifest headManifest) {
        final String value = requiredText(input, "Model identifier", 512);
        return findModel(workingManifest, value).or(() -> findModel(headManifest, value)).map(ModelInfo::id)
                .orElseThrow(() -> new NotFoundException("Model was not found in this branch."));
    }

    private static Optional<ModelInfo> findModel(Manifest manifest, String idOrReference) {
        final ModelInfo direct = manifest.models().get(idOrReference);
        if (direct != null) {
            return Optional.of(direct);
        }
        return manifest.models().values().stream().filter(model -> Objects.equals(model.reference(), idOrReference)).findFirst();
    }

    private static int changedModelCount(Map<String, ModelInfo> before, Map<String, ModelInfo> after) {
        final var ids = new TreeSet<>(before.keySet());
        ids.addAll(after.keySet());
        int changed = 0;
        for (final String id : ids) {
            if (!Objects.equals(before.get(id), after.get(id))) {
                changed++;
            }
        }
        return changed;
    }

    @Override
    public MergedDto merge(String repo, String branch, MergeRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.ADMIN);
        final var key = new BranchKey(repoId, branch);
        final String id = request.getRequestId() == null ? null : uuid(request.getRequestId(), "request ID");
        final String fingerprint = fingerprint(request);

        final var replayed = replay(store, key, ReceiptOperation.MERGE, id, fingerprint, DoltModelStorageRepository.MergedReceiptPayload.class);
        if (replayed.isPresent()) {
            final var r = replayed.get();
            return new MergedDto(DtoConverter.toDto(r.commit()), DtoConverter.toDto(r.state()), DtoConverter.toDto(r.report()));
        }

        final var copy = store.requireCheckout(key);
        expect(copy, request.getEpoch(), request.getRevision(), request.getHead());
        if (copy.state().pendingEdits() != 0) {
            throw new ConflictException("Commit or discard pending changes on the target branch before merging.");
        }
        final var sourceKey = new BranchKey(repoId, request.getSource());
        if (sourceKey.equals(key)) {
            throw new InvalidInputException("Choose a different source branch.");
        }
        final String sourceHead = uuid(request.getSourceHead(), "source head commit ID");
        final CommitInfo mergeCommit = newCommit(request.getMessage().strip(), 0, List.of(copy.state().head(), sourceHead));
        final BranchCheckout next = clean(key, copy.name(), copy.sequence() + 1, mergeCommit.id());

        try {
            final var outcome = store.mergeBranches(copy, sourceKey, sourceHead, mergeCommit, next, receipt(ReceiptOperation.MERGE, id, fingerprint, null), this::validateMergedCandidate);

            if (outcome.conflicted()) {
                final String message = outcome.report().conflicts().isEmpty() ? "Merge conflicted." : outcome.report().conflicts().getFirst().message();
                throw new ConflictException(message, outcome.report(), outcome.diagnostics());
            }
            if (outcome.alreadyMerged()) {
                return new MergedDto(DtoConverter.toDto(outcome.commit()), DtoConverter.toDto(copy.state()), DtoConverter.toDto(outcome.report()));
            }
            workingCopies.invalidateBranch(key);
            return new MergedDto(DtoConverter.toDto(outcome.commit()), DtoConverter.toDto(outcome.nextCheckout().state()), DtoConverter.toDto(outcome.report()));
        } catch (ConflictException conflict) {
            final var retryReplay = replay(store, key, ReceiptOperation.MERGE, id, fingerprint, DoltModelStorageRepository.MergedReceiptPayload.class);
            if (retryReplay.isPresent()) {
                final var r = retryReplay.get();
                return new MergedDto(DtoConverter.toDto(r.commit()), DtoConverter.toDto(r.state()), DtoConverter.toDto(r.report()));
            }
            throw conflict;
        }
    }

    private ModelStorageRepository.MergeCandidate validateMergedCandidate(Manifest manifest, Map<RootKey, Map<String, String>> payloads) {
        final var roots = new TreeMap<RootKey, AstRoot>();
        final var conflicts = new ArrayList<MergeConflict>();
        for (final var key : manifest.keys()) {
            try {
                roots.put(key, BlockSnapshots.decode(manifest.root(key), payloads.getOrDefault(key, Map.of())));
            } catch (IllegalStateException invalid) {
                conflicts.add(new MergeConflict(key.node(), null, invalid.getMessage(), key.model()));
            }
        }
        final var nodeRoots = rootsByNode(roots, conflicts);
        if (!conflicts.isEmpty()) {
            return new ModelStorageRepository.MergeCandidate(manifest, roots, List.copyOf(conflicts), List.of());
        }
        return runtime.write(() -> {
            try (final var view = runtime.restore(manifest.models(), roots)) {
                final var diagnostics = validator.validate(view);
                for (final var issue : diagnostics) {
                    final RootKey root = issue.node() == null ? null : nodeRoots.get(new RootKey(issue.model(), issue.node()));
                    conflicts.add(new MergeConflict(root == null ? null : root.node(), issue.node(), issue.message(), issue.model()));
                }
                final var updated = BlockSnapshots.mutableRoots(manifest);
                view.capture().forEach((key, root) -> updated.get(key.model()).put(key.node(), new Manifest.RootBlocks(root.summary(), manifest.root(key).blocks())));
                return new ModelStorageRepository.MergeCandidate(new Manifest(manifest.models(), updated), roots, List.copyOf(conflicts), diagnostics);
            }
        });
    }

    private static Map<RootKey, RootKey> rootsByNode(Map<RootKey, AstRoot> roots, List<MergeConflict> conflicts) {
        final var result = new HashMap<RootKey, RootKey>();
        final var pending = new ArrayDeque<AstNode>();
        roots.forEach((root, data) -> {
            pending.add(data.tree());
            while (!pending.isEmpty()) {
                final var node = pending.removeFirst();
                final var exists = result.putIfAbsent(new RootKey(root.model(), node.id()), root);
                if (exists != null) {
                    final String message = "Merged model contains duplicate node " + node.id() + ".";
                    conflicts.add(new MergeConflict(root.node(), node.id(), message, root.model()));
                    if (!exists.equals(root)) {
                        conflicts.add(new MergeConflict(exists.node(), node.id(), message, root.model()));
                    }
                }
                node.children().forEach(child -> pending.add(child.node()));
            }
        });
        return result;
    }

    @Override
    public UpgradePreviewDto previewUpgrade(String repo, String branch, UpgradeRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.ADMIN);
        final var key = new BranchKey(repoId, branch);
        final var draft = store.requireCheckout(key);
        expect(draft, request.getEpoch(), request.getRevision(), request.getHead());
        final var plan = prepareUpgrade(key, request);
        final var steps = plan.steps().stream().map(s -> new UpgradeStepDto(s.provider(), s.from(), s.to())).toList();
        return new UpgradePreviewDto(DtoConverter.toDto(draft.state()), steps, plan.models(), plan.changedRoots());
    }

    @Override
    public UpgradeResultDto applyUpgrade(String repo, String branch, UpgradeRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.ADMIN);
        final var key = new BranchKey(repoId, branch);
        final String id = request.getRequestId() == null ? null : uuid(request.getRequestId(), "request ID");
        final String fingerprint = fingerprint(request);

        final var replayed = replay(store, key, ReceiptOperation.UPGRADE, id, fingerprint, UpgradeReceiptPayload.class);
        if (replayed.isPresent()) {
            final var r = replayed.get();
            final var steps = r.steps().stream().map(s -> new UpgradeStepDto(s.provider(), s.from(), s.to())).toList();
            return new UpgradeResultDto(DtoConverter.toDto(r.commit()), DtoConverter.toDto(r.state()), steps, r.models());
        }

        final var draft = store.requireCheckout(key);
        expect(draft, request.getEpoch(), request.getRevision(), request.getHead());
        final var plan = prepareUpgrade(key, request);
        final String message = request.getMessage() == null || request.getMessage().isBlank() ? "Upgrade " + request.getProvider() + " to release " + request.getVersion()
                : request.getMessage().strip();
        final var commit = newCommit(message, plan.changedRoots(), List.of(draft.state().head()));
        final var next = clean(key, draft.name(), draft.sequence() + 1, commit.id());
        final var receiptPayload = new UpgradeReceiptPayload(commit, next.state(), plan.steps(), plan.models());

        try {
            store.upgradeBranch(draft, next, commit, plan.encoded(), receipt(ReceiptOperation.UPGRADE, id, fingerprint, receiptPayload));
            workingCopies.invalidateBranch(key);
            final var steps = plan.steps().stream().map(s -> new UpgradeStepDto(s.provider(), s.from(), s.to())).toList();
            return new UpgradeResultDto(DtoConverter.toDto(commit), DtoConverter.toDto(next.state()), steps, plan.models());
        } catch (ConflictException conflict) {
            final var retryReplay = replay(store, key, ReceiptOperation.UPGRADE, id, fingerprint, UpgradeReceiptPayload.class);
            if (retryReplay.isPresent()) {
                final var r = retryReplay.get();
                final var steps = r.steps().stream().map(s -> new UpgradeStepDto(s.provider(), s.from(), s.to())).toList();
                return new UpgradeResultDto(DtoConverter.toDto(r.commit()), DtoConverter.toDto(r.state()), steps, r.models());
            }
            throw conflict;
        }
    }

    private UpgradePlan prepareUpgrade(BranchKey key, UpgradeRequestDto request) {
        final Manifest workingManifest = store.readWorkingManifest(key);
        final Map<RootKey, AstRoot> roots = store.readAllWorkingRoots(key);
        final var migrated = runtime.write(() -> {
            try (final var view = runtime.restore(workingManifest.models(), roots)) {
                return upgrades.upgrade(view, request.getProvider(), request.getVersion());
            }
        });
        final var delta = new TreeMap<RootKey, RootData>(migrated.roots());
        for (final var rootKey : workingManifest.keys()) {
            if (!migrated.roots().containsKey(rootKey)) {
                delta.put(rootKey, null);
            }
        }
        final var priorPayloads = store.readWorkingBlockPayloads(key, workingManifest.keys());
        final var encoded = blocks.update(workingManifest, migrated.models(), delta, priorPayloads);
        final int changed = workingManifest.changedRoots(encoded.manifest()).size();
        return new UpgradePlan(encoded, migrated.steps(), migrated.affectedModels(), changed);
    }
}
