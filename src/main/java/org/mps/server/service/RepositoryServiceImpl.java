package org.mps.server.service;

import static org.mps.server.model.ValidationSupport.*;
import static org.mps.server.service.CheckoutSupport.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.mps.server.model.AstRoot;
import org.mps.server.model.BlockSnapshots;
import org.mps.server.model.BranchInfo;
import org.mps.server.model.BranchKey;
import org.mps.server.model.CommitInfo;
import org.mps.server.model.ConflictException;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.Manifest;
import org.mps.server.model.MergeDiff;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.NotFoundException;
import org.mps.server.model.Permission;
import org.mps.server.model.RepositoryInfo;
import org.mps.server.model.RootData;
import org.mps.server.model.RootKey;
import org.mps.server.model.ValidationException;
import org.mps.server.mps.CandidateValidator;
import org.mps.server.mps.MpsRuntime;
import org.mps.server.repository.ModelStorageRepository;
import org.mps.server.rest.dto.BranchDto;
import org.mps.server.rest.dto.CommitDto;
import org.mps.server.rest.dto.ForkRequestDto;
import org.mps.server.rest.dto.MergeNodeDto;
import org.mps.server.rest.dto.PageCommitDto;
import org.mps.server.rest.dto.RepositoryDto;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class RepositoryServiceImpl implements RepositoryService {
    private final ModelStorageRepository store;
    private final MpsRuntime runtime;
    private final CandidateValidator validator;
    private final BlockSnapshots blocks;
    private final WorkingCopyService workingCopies;
    private final AuthorizationService authorization;

    public RepositoryServiceImpl(ModelStorageRepository store, MpsRuntime runtime, CandidateValidator validator, BlockSnapshots blocks, WorkingCopyService workingCopies) {
        this(store, runtime, validator, blocks, workingCopies, AuthorizationService.disabled(store));
    }

    @Autowired
    public RepositoryServiceImpl(ModelStorageRepository store, MpsRuntime runtime, CandidateValidator validator, BlockSnapshots blocks, WorkingCopyService workingCopies,
            AuthorizationService authorization) {
        this.store = store;
        this.runtime = runtime;
        this.validator = validator;
        this.blocks = blocks;
        this.workingCopies = workingCopies;
        this.authorization = authorization;
    }

    @Override
    public List<RepositoryDto> listRepositories() {
        final var all = store.listRepositories();
        if (!authorization.enabled()) {
            return all.stream().map(DtoConverter::toDto).toList();
        }
        final var allowed = authorization.accessibleRepositories();
        return all.stream().filter(repo -> allowed.contains(repo.id())).map(DtoConverter::toDto).toList();
    }

    @Override
    public RepositoryDto createRepository(String repositoryName, String modelName) {
        authorization.requireRepositoryCreation();
        final String name = requiredText(repositoryName, "Repository name", 200);
        final var result = provisionNew(name, modelName == null ? "example.main" : modelName, null, false);
        return DtoConverter.toDto(result.repository());
    }

    @Override
    public List<BranchDto> listBranches(String repo) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.READ);
        return store.listBranches(repoId).stream().map(DtoConverter::toDto).toList();
    }

    @Override
    public BranchDto forkBranch(String repo, ForkRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.WRITE);
        final String name = validBranchName(request.getName());
        final String commitId = uuid(request.getCommit(), "commit ID");
        store.requireRevision(repoId, commitId);
        final var initial = clean(new BranchKey(repoId, name), name, 0, commitId);
        return DtoConverter.toDto(store.forkBranch(initial, commitId));
    }

    @Override
    public void deleteBranch(String repo, String branch, String head, String discard, String epoch, Long revision) {
        if (!"true".equalsIgnoreCase(discard) && !"false".equalsIgnoreCase(discard)) {
            throw new InvalidInputException("Discard must be true or false.");
        }
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.ADMIN);
        final var key = new BranchKey(repoId, branch);
        if ("main".equalsIgnoreCase(branch)) {
            throw new ConflictException("The repository's main branch cannot be deleted.");
        }
        final var draft = store.requireCheckout(key);
        expectHead(draft, head);
        if (draft.state().pendingEdits() != 0) {
            if (!Boolean.parseBoolean(discard)) {
                throw new ConflictException("The branch has pending edits. Commit or explicitly discard them before deleting it.");
            }
            if (revision == null) {
                throw stale();
            }
            expect(draft, epoch, revision, head);
        }
        store.deleteBranch(draft);
        workingCopies.invalidateBranch(key);
    }

    @Override
    public PageCommitDto commitHistory(String repo, String branch, int offset, int limit) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.READ);
        return DtoConverter.toCommitPageDto(store.commitHistory(new BranchKey(repoId, branch), offset, limit));
    }

    @Override
    public CommitDto getCommit(String repo, String commit) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.READ);
        final String commitId = uuid(commit, "commit ID");
        return DtoConverter.toDto(store.requireRevision(repoId, commitId).commit());
    }

    @Override
    public List<MergeNodeDto> mergeDetails(String repo, String model, String root, String before, String after, String target) {
        final String repoId = uuid(repo, "repository ID");
        authorization.requireRepository(repoId, Permission.READ);
        final String beforeId = uuid(before, "before commit ID");
        final String afterId = uuid(after, "after commit ID");
        final String targetId = target == null ? null : uuid(target, "target commit ID");

        final Manifest first = store.requireRevision(repoId, beforeId).manifest();
        final Manifest last = store.requireRevision(repoId, afterId).manifest();
        final Manifest ours = targetId == null ? Manifest.empty() : store.requireRevision(repoId, targetId).manifest();

        final var models = new java.util.TreeMap<>(first.models());
        models.putAll(last.models());
        models.putAll(ours.models());
        final String selectedModelRef = model == null ? store.requireRepository(repoId).defaultModelRef() : model;
        final String selectedModelId = new Manifest(models, Map.of()).requireModel(selectedModelRef).id();
        final var rootKey = new RootKey(selectedModelId, root);

        final AstRoot left = first.root(rootKey) == null ? null : store.readRevisionRoot(repoId, beforeId, rootKey);
        final AstRoot right = last.root(rootKey) == null ? null : store.readRevisionRoot(repoId, afterId, rootKey);
        final AstRoot current = ours.root(rootKey) == null ? null : store.readRevisionRoot(repoId, targetId, rootKey);

        if (left == null && right == null && current == null) {
            throw new NotFoundException("Root was not found in these revisions.");
        }
        return MergeDiff.nodes(root, left, right, current, targetId != null).stream().map(DtoConverter::toDto).toList();
    }

    @Override
    public Provisioned provision(String repositoryName, String modelName, String languageProviderId, boolean samples) {
        final String name = requiredText(repositoryName, "Repository name", 200);
        final Optional<Provisioned> existing = findProvisioned(name);
        if (existing.isPresent()) {
            return existing.get();
        }
        try {
            final var result = provisionNew(name, modelName, languageProviderId, samples);
            return new Provisioned(result.repository().id(), result.branch());
        } catch (ConflictException conflict) {
            return findProvisioned(name).orElseThrow(() -> conflict);
        }
    }

    private Provisioning provisionNew(String name, String modelName, String languageProviderId, boolean samples) {
        final String qualifiedModel = qualifiedName(modelName, "Model name");
        final String repoId = UUID.randomUUID().toString();
        final var wanted = languageProviderId == null || languageProviderId.isBlank() ? Map.<String, Integer>of()
                : Map.of(languageProviderId, runtime.currentVersion(languageProviderId));

        final ModelInfo model = runtime.read(() -> runtime.newModel(repoId, qualifiedModel, "main", wanted, List.of()));
        final var models = Map.of(model.id(), model);
        final Map<RootKey, RootData> roots = runtime.write(() -> {
            try (final var view = runtime.restore(models, Map.of())) {
                if (samples && languageProviderId != null && !languageProviderId.isBlank()) {
                    runtime.provider(languageProviderId).seedSampleRoots(view.model(model.id()));
                }
                final var diagnostics = validator.validate(view);
                if (!diagnostics.isEmpty()) {
                    throw new ValidationException(diagnostics);
                }
                return view.capture();
            }
        });
        final var encoded = blocks.update(Manifest.empty(), models, roots, Map.of());
        final var repository = new RepositoryInfo(repoId, name, model.reference());
        final CommitInfo commit = newCommit("Initialize " + name, roots.size(), List.of());
        final var mainBranch = clean(new BranchKey(repoId, "main"), "main", 0, commit.id());
        store.provisionRepository(repository, mainBranch, commit, encoded, authorization.bootstrapAdmin(repoId));
        return new Provisioning(repository, DtoConverter.toDto(mainBranch.branchInfo()));
    }

    private record Provisioning(RepositoryInfo repository, BranchDto branch) {
    }

    private Optional<Provisioned> findProvisioned(String name) {
        return store.findRepositoryByName(name).map(repo -> {
            final BranchInfo main = store.listBranches(repo.id()).stream().filter(b -> "main".equals(b.name())).findFirst()
                    .orElseThrow(() -> new ConflictException("The repository exists. Fork its history to recreate the main branch."));
            return new Provisioned(repo.id(), DtoConverter.toDto(main));
        });
    }
}
