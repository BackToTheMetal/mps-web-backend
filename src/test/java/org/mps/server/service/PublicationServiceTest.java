package org.mps.server.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mps.server.model.Ancestry;
import org.mps.server.model.AstNode;
import org.mps.server.model.AstRoot;
import org.mps.server.model.BlockSnapshots;
import org.mps.server.model.BranchCheckout;
import org.mps.server.model.BranchInfo;
import org.mps.server.model.BranchKey;
import org.mps.server.model.CommitInfo;
import org.mps.server.model.ConflictException;
import org.mps.server.model.Diagnostic;
import org.mps.server.model.Feature;
import org.mps.server.model.Manifest;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.NotFoundException;
import org.mps.server.model.PageResult;
import org.mps.server.model.ProjectBatch;
import org.mps.server.model.ProjectFeed;
import org.mps.server.model.PropertyValue;
import org.mps.server.model.Receipt;
import org.mps.server.model.ReceiptOperation;
import org.mps.server.model.RepositoryInfo;
import org.mps.server.model.RootData;
import org.mps.server.model.RootKey;
import org.mps.server.model.RootSummary;
import org.mps.server.model.ValidationException;
import org.mps.server.model.WorkingCopyState;
import org.mps.server.mps.CandidateValidator;
import org.mps.server.mps.LanguageUpgrades;
import org.mps.server.mps.MpsRuntime;
import org.mps.server.repository.ModelStorageRepository;
import org.mps.server.rest.dto.CommitRequestDto;
import org.mps.server.rest.dto.RootKeyDto;

class PublicationServiceTest {
    private static final String REPO_ID = UUID.randomUUID().toString();
    private static final String BRANCH = "main";
    private static final BranchKey BRANCH_KEY = new BranchKey(REPO_ID, BRANCH);
    private static final String INITIAL_HEAD = UUID.randomUUID().toString();
    private static final Feature CONCEPT = new Feature("c:map", "pkg.MindMap");
    private static final Feature NAME_PROP = new Feature("p:name", "name");

    private static final ModelInfo M1 = new ModelInfo("m1", "r:m1(main.one)", "main", "main.one", List.of(), Map.of());
    private static final ModelInfo M2 = new ModelInfo("m2", "r:m2(main.two)", "main", "main.two", List.of(), Map.of());

    private InMemoryStore store;
    private MpsRuntime runtime;
    private CandidateValidator validator;
    private WorkingCopyService workingCopies;
    private PublicationServiceImpl service;
    private AtomicReference<Map<RootKey, AstRoot>> lastValidatedRoots;
    private AtomicReference<Map<String, ModelInfo>> lastValidatedModels;

    @BeforeEach
    void setUp() {
        store = new InMemoryStore();
        runtime = mock(MpsRuntime.class);
        validator = mock(CandidateValidator.class);
        workingCopies = mock(WorkingCopyService.class);
        lastValidatedModels = new AtomicReference<>();
        lastValidatedRoots = new AtomicReference<>();

        when(runtime.write(any())).thenAnswer(invocation -> {
            final Supplier<?> action = invocation.getArgument(0);
            return action.get();
        });
        when(runtime.restore(anyMap(), anyMap())).thenAnswer(invocation -> {
            final Map<String, ModelInfo> modelsArg = invocation.getArgument(0);
            final Map<RootKey, AstRoot> rootsArg = invocation.getArgument(1);
            lastValidatedModels.set(new TreeMap<>(modelsArg));
            lastValidatedRoots.set(new TreeMap<>(rootsArg));
            return null;
        });
        when(validator.validate(any())).thenReturn(List.of());

        service = new PublicationServiceImpl(store, validator, runtime, mock(LanguageUpgrades.class), new BlockSnapshots(4096), workingCopies);

        final var r1 = rootData("r1", "A", "Map 1");
        final var r2 = rootData("r2", "A", "Map 2");
        store.seedHead(Map.of("m1", M1), Map.of(
                new RootKey("m1", "r1"), r1,
                new RootKey("m1", "r2"), r2));
    }

    @Test
    void commitsOnlySelectedRootAndPreservesUnselectedEditsInWorkingCopy() {
        final var k1 = new RootKey("m1", "r1");
        final var k2 = new RootKey("m1", "r2");
        store.applyWorkingEdits(Map.of("m1", M1), Map.of(
                k1, rootData("r1", "B", "Map 1 Updated"),
                k2, rootData("r2", "C", "Map 2 Uncommitted")), 2);

        final var firstRequest = new CommitRequestDto()
                .epoch(store.checkout.state().epoch())
                .revision(store.checkout.state().revision())
                .head(store.checkout.state().head())
                .message("Commit only r1")
                .requestId(UUID.randomUUID().toString())
                .roots(List.of(new RootKeyDto().model("m1").node("r1")));

        final var published1 = service.commit(REPO_ID, BRANCH, firstRequest);

        assertEquals(1, published1.getState().getChangedRoots());
        assertTrue(published1.getState().getPendingEdits() > 0);
        assertEquals(INITIAL_HEAD, published1.getCommit().getParents().getFirst());

        // Candidate commit snapshot contains r1 updated and r2 still at initial head
        final var commit1Roots = store.readAllRevisionRoots(REPO_ID, published1.getCommit().getId());
        assertEquals("B", commit1Roots.get(k1).folder());
        assertEquals("A", commit1Roots.get(k2).folder());
        assertEquals(commit1Roots.keySet(), lastValidatedRoots.get().keySet());

        // Working copy still retains uncommitted r2 changes
        final var workingAfterFirst = store.readAllWorkingRoots(BRANCH_KEY);
        assertEquals("B", workingAfterFirst.get(k1).folder());
        assertEquals("C", workingAfterFirst.get(k2).folder());

        // Replaying identical selective commit request returns the same result without committing again
        final var replay = service.commit(REPO_ID, BRANCH, firstRequest);
        assertEquals(published1.getCommit().getId(), replay.getCommit().getId());

        // Second commit for r2 finishes all remaining pending changes
        final var secondRequest = new CommitRequestDto()
                .epoch(published1.getState().getEpoch())
                .revision(published1.getState().getRevision())
                .head(published1.getState().getHead())
                .message("Commit remaining r2")
                .roots(List.of(new RootKeyDto().model("r:m1(main.one)").node("r2")));

        final var published2 = service.commit(REPO_ID, BRANCH, secondRequest);
        assertEquals(0, published2.getState().getChangedRoots());
        assertEquals(0, published2.getState().getPendingEdits());
        final var commit2Roots = store.readAllRevisionRoots(REPO_ID, published2.getCommit().getId());
        assertEquals("C", commit2Roots.get(k2).folder());
    }

    @Test
    void selectiveCommitValidatesOnlyCandidateRootsAndBlocksBrokenCandidate() {
        final var k1 = new RootKey("m1", "r1");
        final var k2 = new RootKey("m1", "r2");
        store.applyWorkingEdits(Map.of("m1", M1), Map.of(
                k1, rootData("r1", "Valid", "Valid"),
                k2, rootData("r2", "Broken", "Broken Uncommitted")), 2);

        // Fail validation only if the uncommitted r2 tree is present in the validated view
        when(validator.validate(any())).thenAnswer(invocation -> {
            final AstRoot r2Candidate = lastValidatedRoots.get().get(k2);
            if ("Broken".equals(r2Candidate.folder())) {
                return List.of(new Diagnostic("m1", "r2", "folder", "Uncommitted root invalid"));
            }
            return List.of();
        });

        // Committing r1 ignores uncommitted broken r2 and succeeds
        final var ok = service.commit(REPO_ID, BRANCH, new CommitRequestDto()
                .epoch(store.checkout.state().epoch())
                .revision(store.checkout.state().revision())
                .head(store.checkout.state().head())
                .message("Commit valid r1")
                .roots(List.of(new RootKeyDto().model("m1").node("r1"))));
        assertEquals(1, ok.getState().getChangedRoots());

        // Committing broken r2 fails validation and leaves working copy intact
        assertThrows(ValidationException.class, () -> service.commit(REPO_ID, BRANCH, new CommitRequestDto()
                .epoch(ok.getState().getEpoch())
                .revision(ok.getState().getRevision())
                .head(ok.getState().getHead())
                .message("Commit broken r2")
                .roots(List.of(new RootKeyDto().model("m1").node("r2")))));
    }

    @Test
    void commitsSpecificModelOrSingleRootOfNewModelWhileKeepingOtherChangesUncommitted() {
        final var k1 = new RootKey("m1", "r1");
        final var k3 = new RootKey("m2", "r3");
        final var k4 = new RootKey("m2", "r4");
        store.applyWorkingEdits(Map.of("m1", M1, "m2", M2), Map.of(
                k1, rootData("r1", "EditedM1", "Edited"),
                k3, rootData("r3", "NewRoot3", "Three"),
                k4, rootData("r4", "NewRoot4", "Four")), 4);

        // Commit only r3 inside brand-new model m2: auto-includes m2 metadata, leaves r4 and m1/r1 uncommitted
        final var published = service.commit(REPO_ID, BRANCH, new CommitRequestDto()
                .epoch(store.checkout.state().epoch())
                .revision(store.checkout.state().revision())
                .head(store.checkout.state().head())
                .message("Commit single root in new model")
                .roots(List.of(new RootKeyDto().model("m2").node("r3"))));

        final var committedManifest = store.requireRevision(REPO_ID, published.getCommit().getId()).manifest();
        assertTrue(committedManifest.models().containsKey("m2"));
        assertNotNull(committedManifest.root(k3));
        assertNull(committedManifest.root(k4));
        assertEquals("A", store.readAllRevisionRoots(REPO_ID, published.getCommit().getId()).get(k1).folder());
        assertEquals(2, published.getState().getChangedRoots());
        assertEquals(Set.of("m1", "m2"), lastValidatedModels.get().keySet());

        // Commit whole remaining model m2 (including r4) while still keeping m1/r1 dirty
        final var publishedM2 = service.commit(REPO_ID, BRANCH, new CommitRequestDto()
                .epoch(published.getState().getEpoch())
                .revision(published.getState().getRevision())
                .head(published.getState().getHead())
                .message("Commit remaining model m2")
                .models(List.of("r:m2(main.two)")));

        assertEquals(1, publishedM2.getState().getChangedRoots());
        final var m2Manifest = store.requireRevision(REPO_ID, publishedM2.getCommit().getId()).manifest();
        assertNotNull(m2Manifest.root(k4));
        assertEquals("EditedM1", store.readAllWorkingRoots(BRANCH_KEY).get(k1).folder());
    }

    @Test
    void commitsRootDeletionSelectivelyAndRejectsUnknownOrUnchangedSelections() {
        final var k1 = new RootKey("m1", "r1");
        final var k2 = new RootKey("m1", "r2");
        final var deletionsAndEdits = new HashMap<RootKey, RootData>();
        deletionsAndEdits.put(k1, rootData("r1", "StillEdited", "Map 1"));
        deletionsAndEdits.put(k2, null);
        store.applyWorkingEdits(Map.of("m1", M1), deletionsAndEdits, 2);

        final var base = store.checkout.state();
        assertThrows(NotFoundException.class, () -> service.commit(REPO_ID, BRANCH, new CommitRequestDto()
                .epoch(base.epoch()).revision(base.revision()).head(base.head()).message("Missing model")
                .models(List.of("unknown-model"))));
        assertThrows(NotFoundException.class, () -> service.commit(REPO_ID, BRANCH, new CommitRequestDto()
                .epoch(base.epoch()).revision(base.revision()).head(base.head()).message("Missing root")
                .roots(List.of(new RootKeyDto().model("m1").node("unknown-root")))));

        // Commit deletion of r2 only
        final var deletedCommit = service.commit(REPO_ID, BRANCH, new CommitRequestDto()
                .epoch(base.epoch()).revision(base.revision()).head(base.head()).message("Delete r2 only")
                .roots(List.of(new RootKeyDto().model("m1").node("r2"))));

        final var manifestAfterDelete = store.requireRevision(REPO_ID, deletedCommit.getCommit().getId()).manifest();
        assertNull(manifestAfterDelete.root(k2));
        assertEquals("A", store.readAllRevisionRoots(REPO_ID, deletedCommit.getCommit().getId()).get(k1).folder());
        assertEquals(1, deletedCommit.getState().getChangedRoots());

        // Selection whose existing roots are unchanged relative to HEAD rejects with 409
        final var next = deletedCommit.getState();
        store.seedAdditionalCleanRoot(k2, rootData("r2", "Clean", "Clean Root"));
        assertThrows(ConflictException.class, () -> service.commit(REPO_ID, BRANCH, new CommitRequestDto()
                .epoch(store.checkout.state().epoch()).revision(store.checkout.state().revision()).head(store.checkout.state().head()).message("Unchanged r2")
                .roots(List.of(new RootKeyDto().model("m1").node("r2")))));
    }

    private static RootData rootData(String id, String folder, String name) {
        final var node = new AstNode(id, CONCEPT, List.of(new PropertyValue(NAME_PROP, name)), List.of(), List.of());
        return new RootData(new AstRoot(folder, node), new RootSummary(id, folder, name, CONCEPT.name()));
    }

    private static final class InMemoryStore implements ModelStorageRepository {
        private final BlockSnapshots snapshots = new BlockSnapshots(4096);
        private final Map<String, RevisionSnapshot> commits = new HashMap<>();
        private final Map<String, Map<RootKey, Map<String, String>>> commitPayloads = new HashMap<>();
        private final Map<String, Receipt> receipts = new HashMap<>();

        private Manifest workingManifest = Manifest.empty();
        private Map<RootKey, Map<String, String>> workingPayloads = new TreeMap<>();
        private BranchCheckout checkout;

        void seedHead(Map<String, ModelInfo> models, Map<RootKey, RootData> roots) {
            final var encoded = snapshots.update(Manifest.empty(), models, roots, Map.of());
            final var payloads = new TreeMap<RootKey, Map<String, String>>();
            encoded.roots().forEach((k, v) -> payloads.put(k, new TreeMap<>(v.changedPayloads())));
            workingManifest = encoded.manifest();
            workingPayloads = payloads;
            commitPayloads.put(INITIAL_HEAD, deepCopy(payloads));
            commits.put(INITIAL_HEAD, new RevisionSnapshot(new CommitInfo(INITIAL_HEAD, null, "Initial", "2026-01-01T00:00:00Z", 0, List.of()), workingManifest, INITIAL_HEAD));
            checkout = new BranchCheckout(BRANCH_KEY, BRANCH, 1, new WorkingCopyState(UUID.randomUUID().toString(), 0, INITIAL_HEAD, 0, 0, false), Manifest.empty(), 0, Map.of());
        }

        void seedAdditionalCleanRoot(RootKey key, RootData data) {
            final String headId = checkout.state().head();
            final Manifest headManifest = commits.get(headId).manifest();
            final var headP = commitPayloads.get(headId);
            final var encodedHead = snapshots.update(headManifest, headManifest.models(), Map.of(key, data), headP);
            headP.put(key, new TreeMap<>(encodedHead.roots().get(key).changedPayloads()));
            commits.put(headId, new RevisionSnapshot(commits.get(headId).commit(), encodedHead.manifest(), headId));

            final var encodedWorking = snapshots.update(workingManifest, workingManifest.models(), Map.of(key, data), workingPayloads);
            workingManifest = encodedWorking.manifest();
            workingPayloads.put(key, new TreeMap<>(encodedWorking.roots().get(key).changedPayloads()));
        }

        void applyWorkingEdits(Map<String, ModelInfo> models, Map<RootKey, RootData> changes, long editCount) {
            final var encoded = snapshots.update(workingManifest, models, changes, workingPayloads);
            workingManifest = encoded.manifest();
            encoded.roots().forEach((k, v) -> {
                if (v.deleted()) {
                    workingPayloads.remove(k);
                } else {
                    final var merged = new TreeMap<String, String>();
                    final var existing = workingPayloads.getOrDefault(k, Map.of());
                    v.anchors().keySet().forEach(a -> merged.put(a, v.changedPayloads().getOrDefault(a, existing.get(a))));
                    workingPayloads.put(k, merged);
                }
            });
            final Manifest headManifest = commits.get(checkout.state().head()).manifest();
            final int changed = headManifest.changedRoots(workingManifest).size();
            final var nextState = new WorkingCopyState(checkout.state().epoch(), checkout.state().revision() + 1, checkout.state().head(),
                    checkout.state().pendingEdits() + editCount, changed, false);
            checkout = new BranchCheckout(BRANCH_KEY, BRANCH, checkout.sequence() + 1, nextState, Manifest.empty(), checkout.publishedAt(), Map.of());
        }

        @Override
        public void commitWorkingCopy(BranchCheckout expected, BranchCheckout next, CommitInfo commit, Receipt receipt, ProjectBatch feed, PartialCommit partial) {
            assertEquals(expected, checkout);
            final Manifest candidateManifest;
            final Map<RootKey, Map<String, String>> candidatePayloads;
            if (partial == null) {
                candidateManifest = workingManifest;
                candidatePayloads = deepCopy(workingPayloads);
            } else {
                candidatePayloads = applyDiff(workingPayloads, partial.toCandidate());
                candidateManifest = partial.toCandidate().manifest();
                workingPayloads = applyDiff(candidatePayloads, partial.toWorking());
                workingManifest = partial.toWorking().manifest();
            }
            commits.put(commit.id(), new RevisionSnapshot(commit, candidateManifest, commit.id()));
            commitPayloads.put(commit.id(), candidatePayloads);
            checkout = next;
            if (receipt != null) {
                receipts.put(receipt.operation().wire() + ":" + receipt.id(), receipt);
            }
        }

        private static Map<RootKey, Map<String, String>> applyDiff(Map<RootKey, Map<String, String>> base, BlockSnapshots.Encoded diff) {
            final var next = deepCopy(base);
            diff.roots().forEach((k, v) -> {
                if (v.deleted()) {
                    next.remove(k);
                } else {
                    final var merged = new TreeMap<String, String>();
                    final var existing = next.getOrDefault(k, Map.of());
                    v.anchors().keySet().forEach(a -> merged.put(a, v.changedPayloads().getOrDefault(a, existing.get(a))));
                    next.put(k, merged);
                }
            });
            return next;
        }

        private static Map<RootKey, Map<String, String>> deepCopy(Map<RootKey, Map<String, String>> src) {
            final var copy = new TreeMap<RootKey, Map<String, String>>();
            src.forEach((k, v) -> copy.put(k, new TreeMap<>(v)));
            return copy;
        }

        @Override
        public BranchCheckout requireCheckout(BranchKey key) {
            return checkout;
        }

        @Override
        public RevisionSnapshot requireRevision(String repoId, String commitId) {
            return commits.get(commitId);
        }

        @Override
        public Manifest readWorkingManifest(BranchKey key) {
            return workingManifest;
        }

        @Override
        public Map<RootKey, AstRoot> readAllWorkingRoots(BranchKey key) {
            final var out = new TreeMap<RootKey, AstRoot>();
            workingManifest.keys().forEach(k -> out.put(k, BlockSnapshots.decode(workingManifest.root(k), workingPayloads.get(k))));
            return out;
        }

        @Override
        public Map<RootKey, AstRoot> readAllRevisionRoots(String repoId, String commitId) {
            final Manifest m = commits.get(commitId).manifest();
            final var p = commitPayloads.get(commitId);
            final var out = new TreeMap<RootKey, AstRoot>();
            m.keys().forEach(k -> out.put(k, BlockSnapshots.decode(m.root(k), p.get(k))));
            return out;
        }

        @Override
        public Map<RootKey, Map<String, String>> readWorkingBlockPayloads(BranchKey key, Set<RootKey> roots) {
            final var out = new TreeMap<RootKey, Map<String, String>>();
            roots.forEach(k -> out.put(k, workingPayloads.getOrDefault(k, Map.of())));
            return out;
        }

        @Override
        public Map<RootKey, Map<String, String>> readRevisionBlockPayloads(String repoId, String commitId, Set<RootKey> roots) {
            final var p = commitPayloads.get(commitId);
            final var out = new TreeMap<RootKey, Map<String, String>>();
            roots.forEach(k -> out.put(k, p.getOrDefault(k, Map.of())));
            return out;
        }

        @Override
        public Optional<Receipt> findReceipt(BranchKey key, ReceiptOperation operation, String requestId) {
            return Optional.ofNullable(receipts.get(operation.wire() + ":" + requestId));
        }

        @Override public List<RepositoryInfo> listRepositories() { throw new UnsupportedOperationException(); }
        @Override public RepositoryInfo requireRepository(String repoId) { throw new UnsupportedOperationException(); }
        @Override public Optional<RepositoryInfo> findRepositoryByName(String name) { throw new UnsupportedOperationException(); }
        @Override public List<BranchInfo> listBranches(String repoId) { throw new UnsupportedOperationException(); }
        @Override public PageResult<CommitInfo> commitHistory(BranchKey key, int offset, int limit) { throw new UnsupportedOperationException(); }
        @Override public Ancestry ancestry(String repoId, String targetCommitId, String sourceCommitId) { throw new UnsupportedOperationException(); }
        @Override public AstRoot readWorkingRoot(BranchKey key, RootKey rootKey) { throw new UnsupportedOperationException(); }
        @Override public AstRoot readRevisionRoot(String repoId, String commitId, RootKey rootKey) { throw new UnsupportedOperationException(); }
        @Override public Map<RootKey, AstRoot> readWorkingModelRoots(BranchKey key, String modelId) { throw new UnsupportedOperationException(); }
        @Override public Map<RootKey, AstRoot> readRevisionModelRoots(String repoId, String commitId, String modelId) { throw new UnsupportedOperationException(); }
        @Override public ProjectFeed readChanges(BranchKey key, String epoch, long since) { throw new UnsupportedOperationException(); }
        @Override public void provisionRepository(RepositoryInfo r, BranchCheckout b, CommitInfo c, BlockSnapshots.Encoded e, org.mps.server.model.AclEntry bootstrapAdmin) { throw new UnsupportedOperationException(); }
        @Override public BranchInfo forkBranch(BranchCheckout initialBranch, String fromCommitId) { throw new UnsupportedOperationException(); }
        @Override public void deleteBranch(BranchCheckout expected) { throw new UnsupportedOperationException(); }
        @Override public void saveWorkingChanges(BranchCheckout e, BranchCheckout n, BlockSnapshots.Encoded enc, boolean m, Receipt r, ProjectBatch f) { throw new UnsupportedOperationException(); }
        @Override public void discardWorkingChanges(BranchCheckout e, BranchCheckout r, Receipt rc) { throw new UnsupportedOperationException(); }
        @Override public MergeOutcome mergeBranches(BranchCheckout e, BranchKey s, String sh, CommitInfo m, BranchCheckout n, Receipt r, BiFunction<Manifest, Map<RootKey, Map<String, String>>, MergeCandidate> v) { throw new UnsupportedOperationException(); }
        @Override public void upgradeBranch(BranchCheckout e, BranchCheckout n, CommitInfo u, BlockSnapshots.Encoded enc, Receipt r) { throw new UnsupportedOperationException(); }
    }
}
