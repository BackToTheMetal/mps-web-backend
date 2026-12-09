package org.mps.server.repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;

import org.mps.server.model.AclEntry;
import org.mps.server.model.Ancestry;
import org.mps.server.model.AstRoot;
import org.mps.server.model.BlockSnapshots;
import org.mps.server.model.BranchCheckout;
import org.mps.server.model.BranchInfo;
import org.mps.server.model.BranchKey;
import org.mps.server.model.CommitInfo;
import org.mps.server.model.Diagnostic;
import org.mps.server.model.Manifest;
import org.mps.server.model.MergeConflict;
import org.mps.server.model.MergeReport;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.PageResult;
import org.mps.server.model.ProjectBatch;
import org.mps.server.model.ProjectFeed;
import org.mps.server.model.Receipt;
import org.mps.server.model.ReceiptOperation;
import org.mps.server.model.RepositoryInfo;
import org.mps.server.model.RootKey;

public interface ModelStorageRepository {
    int RETAINED_BATCHES = 256;

    record RevisionSnapshot(
            CommitInfo commit,
            Manifest manifest,
            String nativeHash) {
    }

    record MergeCandidate(
            Manifest manifest,
            Map<RootKey, AstRoot> roots,
            List<MergeConflict> conflicts,
            List<Diagnostic> diagnostics) {
    }

    record MergeOutcome(
            boolean alreadyMerged,
            boolean conflicted,
            CommitInfo commit,
            BranchCheckout nextCheckout,
            MergeReport report,
            List<Diagnostic> diagnostics) {
    }

    record PartialCommit(
            BlockSnapshots.Encoded toCandidate,
            boolean commitModelsChanged,
            BlockSnapshots.Encoded toWorking,
            boolean restoreModelsChanged) {
    }

    List<RepositoryInfo> listRepositories();

    RepositoryInfo requireRepository(String repoId);

    Optional<RepositoryInfo> findRepositoryByName(String name);

    List<BranchInfo> listBranches(String repoId);

    BranchCheckout requireCheckout(BranchKey key);

    RevisionSnapshot requireRevision(String repoId, String commitId);

    PageResult<CommitInfo> commitHistory(BranchKey key, int offset, int limit);

    Ancestry ancestry(String repoId, String targetCommitId, String sourceCommitId);

    Map<RootKey, Map<String, String>> readWorkingBlockPayloads(BranchKey key, Set<RootKey> roots);

    Map<RootKey, Map<String, String>> readRevisionBlockPayloads(String repoId, String commitId, Set<RootKey> roots);

    AstRoot readWorkingRoot(BranchKey key, RootKey rootKey);

    AstRoot readRevisionRoot(String repoId, String commitId, RootKey rootKey);

    Map<RootKey, AstRoot> readWorkingModelRoots(BranchKey key, String modelId);

    Map<RootKey, AstRoot> readRevisionModelRoots(String repoId, String commitId, String modelId);

    Map<RootKey, AstRoot> readAllWorkingRoots(BranchKey key);

    Map<RootKey, AstRoot> readAllRevisionRoots(String repoId, String commitId);

    Manifest readWorkingManifest(BranchKey key);

    Optional<Receipt> findReceipt(BranchKey key, ReceiptOperation operation, String requestId);

    ProjectFeed readChanges(BranchKey key, String epoch, long since);

    void provisionRepository(RepositoryInfo repository, BranchCheckout initialBranch, CommitInfo initialCommit, BlockSnapshots.Encoded encoded,
            AclEntry bootstrapAdmin);

    BranchInfo forkBranch(BranchCheckout initialBranch, String fromCommitId);

    void deleteBranch(BranchCheckout expected);

    void saveWorkingChanges(BranchCheckout expected, BranchCheckout next, BlockSnapshots.Encoded encoded, boolean modelsChanged, Receipt receipt, ProjectBatch feed);

    void discardWorkingChanges(BranchCheckout expected, BranchCheckout reset, Receipt receipt);

    default void commitWorkingCopy(BranchCheckout expected, BranchCheckout next, CommitInfo commit, Receipt receipt, ProjectBatch feed) {
        commitWorkingCopy(expected, next, commit, receipt, feed, null);
    }

    void commitWorkingCopy(BranchCheckout expected, BranchCheckout next, CommitInfo commit, Receipt receipt, ProjectBatch feed, PartialCommit partial);

    MergeOutcome mergeBranches(BranchCheckout expectedTarget, BranchKey sourceKey, String sourceHeadCommitId, CommitInfo mergeCommit, BranchCheckout nextTarget, Receipt receipt,
            BiFunction<Manifest, Map<RootKey, Map<String, String>>, MergeCandidate> semanticValidator);

    void upgradeBranch(BranchCheckout expected, BranchCheckout next, CommitInfo upgradeCommit, BlockSnapshots.Encoded encoded, Receipt receipt);

    default List<AclEntry> listRepositoryAcls(String repoId) {
        return List.of();
    }

    default List<AclEntry> findPrincipalAcls(String repoId, String userId, Set<String> groups) {
        return List.of();
    }

    default Set<String> listAccessibleRepositoryIds(String userId, Set<String> groups) {
        return Set.of();
    }

    default void saveAcl(AclEntry entry) {
    }

    default boolean deleteAcl(String repoId, String aclId) {
        return false;
    }
}
