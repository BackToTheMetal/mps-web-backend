package org.mps.server.service;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mps.server.model.AccessDeniedException;
import org.mps.server.model.AccessPrincipal;
import org.mps.server.model.AclEntry;
import org.mps.server.model.AclScope;
import org.mps.server.model.AclSubjectType;
import org.mps.server.model.Permission;
import org.mps.server.model.PrincipalProvider;
import org.mps.server.repository.ModelStorageRepository;

class AuthorizationServiceTest {
    private static final String REPO = UUID.randomUUID().toString();
    private static final String MODEL = UUID.randomUUID().toString();

    @Test
    void resolvesHierarchyFromRepositoryToModelToLongestFolderToRoot() {
        final List<AclEntry> acls = List.of(
                new AclEntry("1", REPO, AclSubjectType.GROUP, "devs", AclScope.REPOSITORY, null, null, null, Permission.READ),
                new AclEntry("2", REPO, AclSubjectType.USER, "alice", AclScope.MODEL, MODEL, null, null, Permission.WRITE),
                new AclEntry("3", REPO, AclSubjectType.GROUP, "devs", AclScope.FOLDER, MODEL, "Team", null, Permission.READ),
                new AclEntry("4", REPO, AclSubjectType.USER, "alice", AclScope.FOLDER, MODEL, "Team/Alice", null, Permission.WRITE),
                new AclEntry("5", REPO, AclSubjectType.USER, "alice", AclScope.ROOT, MODEL, null, "root-locked", Permission.DENY));

        assertEquals(Permission.READ, AuthorizationService.resolvePermission(acls, null, null, null));
        assertEquals(Permission.WRITE, AuthorizationService.resolvePermission(acls, MODEL, "Other", "root-1"));
        assertEquals(Permission.READ, AuthorizationService.resolvePermission(acls, MODEL, "Team/Bob", "root-2"));
        assertEquals(Permission.WRITE, AuthorizationService.resolvePermission(acls, MODEL, "Team/Alice/Sub", "root-3"));
        assertEquals(Permission.DENY, AuthorizationService.resolvePermission(acls, MODEL, "Team/Alice", "root-locked"));
    }

    @Test
    void denyOverridesGrantAtSameSpecificityTier() {
        final List<AclEntry> acls = List.of(
                new AclEntry("1", REPO, AclSubjectType.GROUP, "admins", AclScope.FOLDER, MODEL, "Sensitive", null, Permission.ADMIN),
                new AclEntry("2", REPO, AclSubjectType.USER, "bob", AclScope.FOLDER, MODEL, "Sensitive", null, Permission.DENY));

        assertEquals(Permission.DENY, AuthorizationService.resolvePermission(acls, MODEL, "Sensitive/Plan", "r1"));
    }

    @Test
    void enforcesReadWriteAdminChecksAndAclManagement() {
        final var store = new InMemoryAclRepo();
        store.saveAcl(new AclEntry("1", REPO, AclSubjectType.USER, "alice", AclScope.REPOSITORY, null, null, null, Permission.READ));
        store.saveAcl(new AclEntry("2", REPO, AclSubjectType.USER, "alice", AclScope.FOLDER, MODEL, "Team/Alice", null, Permission.WRITE));
        store.saveAcl(new AclEntry("3", REPO, AclSubjectType.USER, "admin", AclScope.REPOSITORY, null, null, null, Permission.ADMIN));

        final var aliceAuthz = new AuthorizationService(store, fixedPrincipal("alice", Set.of()));
        assertTrue(aliceAuthz.canRead(REPO, MODEL, "Other", "r1"));
        aliceAuthz.requireRoot(REPO, MODEL, "Team/Alice", "r1", Permission.WRITE);
        assertThrows(AccessDeniedException.class, () -> aliceAuthz.requireRoot(REPO, MODEL, "Team/Bob", "r2", Permission.WRITE));
        assertThrows(AccessDeniedException.class, () -> aliceAuthz.listPermissions(REPO));

        final var adminAuthz = new AuthorizationService(store, fixedPrincipal("admin", Set.of()));
        assertEquals(3, adminAuthz.listPermissions(REPO).size());
    }

    @Test
    void upsertReplacesExistingPermissionAndRespectsRepositoryDenyInAccessibleList() {
        final var store = new InMemoryAclRepo();
        store.saveAcl(new AclEntry("admin", REPO, AclSubjectType.USER, "admin", AclScope.REPOSITORY, null, null, null, Permission.ADMIN));
        final var adminAuthz = new AuthorizationService(store, fixedPrincipal("admin", Set.of()));

        final var writeReq = new org.mps.server.rest.dto.AclGrantRequestDto(
                org.mps.server.rest.dto.AclSubjectTypeDto.USER,
                "alice",
                org.mps.server.rest.dto.AclScopeTypeDto.FOLDER,
                org.mps.server.rest.dto.PermissionLevelDto.WRITE)
                .modelId(MODEL)
                .folderPrefix("Team/Alice");
        final var first = adminAuthz.upsertPermission(REPO, writeReq);
        final var second = adminAuthz.upsertPermission(REPO, writeReq.permission(org.mps.server.rest.dto.PermissionLevelDto.READ));
        assertEquals(first.getId(), second.getId());
        assertEquals(2, adminAuthz.listPermissions(REPO).size());

        final var aliceAuthz = new AuthorizationService(store, fixedPrincipal("alice", Set.of("devs")));
        final var acl = aliceAuthz.forRepository(REPO);
        assertTrue(acl.canRead(MODEL, "Team/Alice", "r1"));
        assertThrows(AccessDeniedException.class, () -> acl.requireRoot(MODEL, "Team/Alice", "r1", Permission.WRITE));

        adminAuthz.upsertPermission(REPO, new org.mps.server.rest.dto.AclGrantRequestDto(
                org.mps.server.rest.dto.AclSubjectTypeDto.GROUP, "devs",
                org.mps.server.rest.dto.AclScopeTypeDto.REPOSITORY,
                org.mps.server.rest.dto.PermissionLevelDto.READ));
        final var bobAuthz = new AuthorizationService(store, fixedPrincipal("bob", Set.of("devs")));
        assertTrue(bobAuthz.accessibleRepositories().contains(REPO));

        adminAuthz.upsertPermission(REPO, new org.mps.server.rest.dto.AclGrantRequestDto(
                org.mps.server.rest.dto.AclSubjectTypeDto.USER, "bob",
                org.mps.server.rest.dto.AclScopeTypeDto.REPOSITORY,
                org.mps.server.rest.dto.PermissionLevelDto.DENY));
        assertFalse(bobAuthz.accessibleRepositories().contains(REPO));
        assertTrue(aliceAuthz.accessibleRepositories().contains(REPO));
    }

    private static PrincipalProvider fixedPrincipal(String id, Set<String> groups) {
        return new PrincipalProvider() {
            @Override
            public boolean enabled() {
                return true;
            }

            @Override
            public AccessPrincipal currentPrincipal() {
                return new AccessPrincipal(id, groups);
            }
        };
    }

    private static final class InMemoryAclRepo implements ModelStorageRepository {
        private final List<AclEntry> acls = new ArrayList<>();

        @Override
        public List<AclEntry> listRepositoryAcls(String repoId) {
            return acls.stream().filter(a -> a.repoId().equals(repoId)).toList();
        }

        @Override
        public List<AclEntry> findPrincipalAcls(String repoId, String userId, Set<String> groups) {
            return acls.stream()
                    .filter(a -> a.repoId().equals(repoId))
                    .filter(a -> (a.subjectType() == AclSubjectType.USER && a.subjectId().equals(userId))
                            || (a.subjectType() == AclSubjectType.GROUP && groups.contains(a.subjectId())))
                    .toList();
        }

        @Override
        public void saveAcl(AclEntry entry) {
            acls.removeIf(existing -> existing.id().equals(entry.id()));
            acls.add(entry);
        }

        @Override
        public Set<String> listAccessibleRepositoryIds(String userId, Set<String> groups) {
            return acls.stream()
                    .filter(a -> a.permission() != Permission.DENY)
                    .filter(a -> (a.subjectType() == AclSubjectType.USER && a.subjectId().equals(userId))
                            || (a.subjectType() == AclSubjectType.GROUP && groups.contains(a.subjectId())))
                    .map(AclEntry::repoId)
                    .collect(java.util.stream.Collectors.toSet());
        }

        @Override public List<org.mps.server.model.RepositoryInfo> listRepositories() { throw new UnsupportedOperationException(); }
        @Override public org.mps.server.model.RepositoryInfo requireRepository(String repoId) { throw new UnsupportedOperationException(); }
        @Override public java.util.Optional<org.mps.server.model.RepositoryInfo> findRepositoryByName(String name) { throw new UnsupportedOperationException(); }
        @Override public List<org.mps.server.model.BranchInfo> listBranches(String repoId) { throw new UnsupportedOperationException(); }
        @Override public org.mps.server.model.BranchCheckout requireCheckout(org.mps.server.model.BranchKey key) { throw new UnsupportedOperationException(); }
        @Override public RevisionSnapshot requireRevision(String repoId, String commitId) { throw new UnsupportedOperationException(); }
        @Override public org.mps.server.model.PageResult<org.mps.server.model.CommitInfo> commitHistory(org.mps.server.model.BranchKey key, int offset, int limit) { throw new UnsupportedOperationException(); }
        @Override public org.mps.server.model.Ancestry ancestry(String repoId, String targetCommitId, String sourceCommitId) { throw new UnsupportedOperationException(); }
        @Override public java.util.Map<org.mps.server.model.RootKey, java.util.Map<String, String>> readWorkingBlockPayloads(org.mps.server.model.BranchKey key, Set<org.mps.server.model.RootKey> roots) { throw new UnsupportedOperationException(); }
        @Override public java.util.Map<org.mps.server.model.RootKey, java.util.Map<String, String>> readRevisionBlockPayloads(String repoId, String commitId, Set<org.mps.server.model.RootKey> roots) { throw new UnsupportedOperationException(); }
        @Override public org.mps.server.model.AstRoot readWorkingRoot(org.mps.server.model.BranchKey key, org.mps.server.model.RootKey rootKey) { throw new UnsupportedOperationException(); }
        @Override public org.mps.server.model.AstRoot readRevisionRoot(String repoId, String commitId, org.mps.server.model.RootKey rootKey) { throw new UnsupportedOperationException(); }
        @Override public java.util.Map<org.mps.server.model.RootKey, org.mps.server.model.AstRoot> readWorkingModelRoots(org.mps.server.model.BranchKey key, String modelId) { throw new UnsupportedOperationException(); }
        @Override public java.util.Map<org.mps.server.model.RootKey, org.mps.server.model.AstRoot> readRevisionModelRoots(String repoId, String commitId, String modelId) { throw new UnsupportedOperationException(); }
        @Override public java.util.Map<org.mps.server.model.RootKey, org.mps.server.model.AstRoot> readAllWorkingRoots(org.mps.server.model.BranchKey key) { throw new UnsupportedOperationException(); }
        @Override public java.util.Map<org.mps.server.model.RootKey, org.mps.server.model.AstRoot> readAllRevisionRoots(String repoId, String commitId) { throw new UnsupportedOperationException(); }
        @Override public org.mps.server.model.Manifest readWorkingManifest(org.mps.server.model.BranchKey key) { throw new UnsupportedOperationException(); }
        @Override public java.util.Optional<org.mps.server.model.Receipt> findReceipt(org.mps.server.model.BranchKey key, org.mps.server.model.ReceiptOperation operation, String requestId) { throw new UnsupportedOperationException(); }
        @Override public org.mps.server.model.ProjectFeed readChanges(org.mps.server.model.BranchKey key, String epoch, long since) { throw new UnsupportedOperationException(); }
        @Override public void provisionRepository(org.mps.server.model.RepositoryInfo repository, org.mps.server.model.BranchCheckout initialBranch, org.mps.server.model.CommitInfo initialCommit, org.mps.server.model.BlockSnapshots.Encoded encoded, AclEntry bootstrapAdmin) { throw new UnsupportedOperationException(); }
        @Override public org.mps.server.model.BranchInfo forkBranch(org.mps.server.model.BranchCheckout initialBranch, String fromCommitId) { throw new UnsupportedOperationException(); }
        @Override public void deleteBranch(org.mps.server.model.BranchCheckout expected) { throw new UnsupportedOperationException(); }
        @Override public void saveWorkingChanges(org.mps.server.model.BranchCheckout expected, org.mps.server.model.BranchCheckout next, org.mps.server.model.BlockSnapshots.Encoded encoded, boolean modelsChanged, org.mps.server.model.Receipt receipt, org.mps.server.model.ProjectBatch feed) { throw new UnsupportedOperationException(); }
        @Override public void discardWorkingChanges(org.mps.server.model.BranchCheckout expected, org.mps.server.model.BranchCheckout reset, org.mps.server.model.Receipt receipt) { throw new UnsupportedOperationException(); }
        @Override public void commitWorkingCopy(org.mps.server.model.BranchCheckout expected, org.mps.server.model.BranchCheckout next, org.mps.server.model.CommitInfo commit, org.mps.server.model.Receipt receipt, org.mps.server.model.ProjectBatch feed, PartialCommit partial) { throw new UnsupportedOperationException(); }
        @Override public MergeOutcome mergeBranches(org.mps.server.model.BranchCheckout expectedTarget, org.mps.server.model.BranchKey sourceKey, String sourceHeadCommitId, org.mps.server.model.CommitInfo mergeCommit, org.mps.server.model.BranchCheckout nextTarget, org.mps.server.model.Receipt receipt, java.util.function.BiFunction<org.mps.server.model.Manifest, java.util.Map<org.mps.server.model.RootKey, java.util.Map<String, String>>, MergeCandidate> semanticValidator) { throw new UnsupportedOperationException(); }
        @Override public void upgradeBranch(org.mps.server.model.BranchCheckout expected, org.mps.server.model.BranchCheckout next, org.mps.server.model.CommitInfo upgradeCommit, org.mps.server.model.BlockSnapshots.Encoded encoded, org.mps.server.model.Receipt receipt) { throw new UnsupportedOperationException(); }
    }
}
