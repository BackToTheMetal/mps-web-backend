package org.mps.server.repository;

import static org.mps.server.repository.SqlSupport.*;

import com.fasterxml.jackson.core.type.TypeReference;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiFunction;

import org.mps.server.model.AclEntry;
import org.mps.server.model.AclScope;
import org.mps.server.model.AclSubjectType;
import org.mps.server.model.Ancestry;
import org.mps.server.model.AstRoot;
import org.mps.server.model.BlockSnapshots;
import org.mps.server.model.BranchCheckout;
import org.mps.server.model.BranchInfo;
import org.mps.server.model.BranchKey;
import org.mps.server.model.CommitInfo;
import org.mps.server.model.ConflictException;
import org.mps.server.model.Diagnostic;
import org.mps.server.model.JsonCodec;
import org.mps.server.model.ReceiptOperation;
import org.mps.server.model.LanguageVersion;
import org.mps.server.model.Manifest;
import org.mps.server.model.MergeChangeKind;
import org.mps.server.model.MergeConflict;
import org.mps.server.model.MergeModelChange;
import org.mps.server.model.MergeReport;
import org.mps.server.model.MergeRootChange;
import org.mps.server.model.MergeStatus;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.NotFoundException;
import org.mps.server.model.PageResult;
import org.mps.server.model.Permission;
import org.mps.server.model.ProjectBatch;
import org.mps.server.model.ProjectFeed;
import org.mps.server.model.Receipt;
import org.mps.server.model.ReceiptOperation;
import org.mps.server.model.RepositoryInfo;
import org.mps.server.model.RootKey;
import org.mps.server.model.RootSummary;
import org.mps.server.model.WorkingCopyState;
import org.springframework.stereotype.Repository;

@Repository
public class DoltModelStorageRepository implements ModelStorageRepository {
    private static final String AUTHOR = "MPS Model Server <mps-server@localhost>";
    private static final int PARAM_BATCH = 256;
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, LanguageVersion>> LANG_MAP = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Map<String, Long>>> ROOT_VERSIONS_MAP = new TypeReference<>() {
    };

    private record TagAttributes(
            String time,
            int edits) {
    }

    private record TagRef(
            String commitId,
            String hash,
            TagAttributes attributes) {
    }

    private record NativeLogRow(
            String hash,
            String message,
            List<String> parents) {
    }

    private record RestoreWorking(
            Map<String, ModelInfo> models,
            boolean modelsChanged,
            List<BlockSnapshots.EncodedRoot> roots) {
        static RestoreWorking from(BlockSnapshots.Encoded encoded, boolean modelsChanged) {
            return new RestoreWorking(encoded.manifest().models(), modelsChanged, List.copyOf(encoded.roots().values()));
        }
    }

    private record PendingIntent(
            ReceiptOperation operation,
            BranchCheckout nextCheckout,
            CommitInfo commit,
            Receipt receipt,
            ProjectBatch feed,
            RestoreWorking restoreWorking) {
        PendingIntent(ReceiptOperation operation, BranchCheckout nextCheckout, CommitInfo commit, Receipt receipt, ProjectBatch feed) {
            this(operation, nextCheckout, commit, receipt, feed, null);
        }
    }

    private enum DoltDiffType {
        ADDED("added", MergeChangeKind.ADDED),
        REMOVED("removed", MergeChangeKind.DELETED),
        MODIFIED("modified", MergeChangeKind.MODIFIED);

        private final String sqlValue;
        private final MergeChangeKind mergeKind;

        DoltDiffType(String sqlValue, MergeChangeKind mergeKind) {
            this.sqlValue = sqlValue;
            this.mergeKind = mergeKind;
        }

        static DoltDiffType fromSql(String value) {
            for (final DoltDiffType type : values()) {
                if (type.sqlValue.equals(value)) {
                    return type;
                }
            }
            return MODIFIED;
        }
    }

    private final DoltSessionManager sessions;

    public DoltModelStorageRepository(DoltSessionManager sessions) {
        this.sessions = sessions;
        sessions.connect(connection -> {
            requireSchema(connection);
            recoverAllIntents(connection);
            return null;
        });
    }

    private static void requireSchema(Connection connection) throws SQLException {
        final String message = "Apply the Dolt Liquibase changelog before starting the server.";
        try {
            final Integer present = first(connection, "SELECT 1 FROM changelog WHERE id = '003-initialize-dolt-baseline' AND author = 'mps-server'", row -> row.getInt(1));
            if (present == null) {
                throw new IllegalStateException(message);
            }
        } catch (SQLException failure) {
            throw new SQLException(message, failure.getSQLState(), failure);
        }
    }

    private void recoverAllIntents(Connection connection) throws SQLException {
        final var intents = rows(connection, "SELECT repo_id, branch_id, intent_json FROM publication_intent ORDER BY repo_id, branch_id",
                row -> Map.entry(new BranchKey(row.getString(1), row.getString(2)), JsonCodec.read(row.getString(3), PendingIntent.class)));
        for (final var entry : intents) {
            recoverIntent(connection, entry.getKey(), entry.getValue());
        }
    }

    private void recoverIntent(Connection connection, BranchKey key, PendingIntent intent) throws SQLException {
        final String nativeBranch = nativeBranch(key);
        final String branchHash = branchHash(connection, nativeBranch);
        if (branchHash == null) {
            update(connection, "DELETE FROM publication_intent WHERE repo_id = ? AND branch_id = ?", key.repository(), key.branch());
            return;
        }
        sessions.use(connection, nativeBranch);
        try {
            final boolean committed = first(connection, "SELECT 1 FROM repo_commit_meta AS OF ? WHERE commit_id = ?", row -> row.getInt(1), branchHash,
                    intent.commit().id()) != null;
            if (!committed) {
                if (isMerging(connection)) {
                    execute(connection, "CALL DOLT_MERGE('--abort')");
                }
                applyRestore(connection, intent.restoreWorking());
                sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
                update(connection, "DELETE FROM publication_intent WHERE repo_id = ? AND branch_id = ?", key.repository(), key.branch());
                return;
            }
            applyRestore(connection, intent.restoreWorking());
            tagRevision(connection, key.repository(), intent.commit(), branchHash);
        } finally {
            sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
        }
        Receipt finalReceipt = intent.receipt();
        if (intent.operation() == ReceiptOperation.MERGE && (finalReceipt.resultJson() == null || finalReceipt.resultJson().isEmpty())) {
            final NativeLogRow log = nativeCommit(connection, branchHash);
            final String parentHash = log.parents().isEmpty() ? branchHash : log.parents().getFirst();
            final String previousHead = taggedRevisionId(connection, key.repository(), parentHash);
            final MergeReport report = buildReport(connection, MergeStatus.MERGED, previousHead, intent.commit().id(), null, parentHash, branchHash, List.of());
            finalReceipt = new Receipt(finalReceipt.operation(), finalReceipt.id(), finalReceipt.fingerprint(),
                    JsonCodec.write(new MergedReceiptPayload(intent.commit(), intent.nextCheckout().state(), report)));
        }
        final Receipt receiptToSave = finalReceipt;
        transaction(connection, tx -> {
            updateBranchCatalog(tx, intent.nextCheckout(), receiptToSave, intent.feed());
            update(tx, "DELETE FROM publication_intent WHERE repo_id = ? AND branch_id = ?", key.repository(), key.branch());
            return null;
        });
    }

    @Override
    public List<RepositoryInfo> listRepositories() {
        return sessions.connect(connection -> rows(connection, "SELECT id, name, default_model_ref FROM catalog_repository ORDER BY name, id",
                row -> new RepositoryInfo(row.getString(1), row.getString(2), row.getString(3))));
    }

    @Override
    public RepositoryInfo requireRepository(String repoId) {
        return sessions.connect(connection -> requireRepository(connection, repoId));
    }

    @Override
    public Optional<RepositoryInfo> findRepositoryByName(String name) {
        return sessions.connect(connection -> Optional.ofNullable(first(connection, "SELECT id, name, default_model_ref FROM catalog_repository WHERE name = ?",
                row -> new RepositoryInfo(row.getString(1), row.getString(2), row.getString(3)), name)));
    }

    @Override
    public List<AclEntry> listRepositoryAcls(String repoId) {
        return sessions.connect(connection -> {
            requireRepository(connection, repoId);
            return rows(connection,
                    "SELECT id, repo_id, subject_type, subject_id, scope_type, model_id, folder_prefix, root_id, permission "
                            + "FROM catalog_acl WHERE repo_id = ? ORDER BY scope_type, subject_type, subject_id, id",
                    DoltModelStorageRepository::readAclRow, repoId);
        });
    }

    @Override
    public List<AclEntry> findPrincipalAcls(String repoId, String userId, Set<String> groups) {
        return sessions.connect(connection -> {
            requireRepository(connection, repoId);
            final var params = new ArrayList<Object>();
            params.add(repoId);
            params.add(userId);
            final var sql = new StringBuilder(
                    "SELECT id, repo_id, subject_type, subject_id, scope_type, model_id, folder_prefix, root_id, permission "
                            + "FROM catalog_acl WHERE repo_id = ? AND ((subject_type = 'USER' AND subject_id = ?)");
            if (groups != null && !groups.isEmpty()) {
                sql.append(" OR (subject_type = 'GROUP' AND subject_id IN (");
                int i = 0;
                for (final String group : groups) {
                    if (i++ > 0) {
                        sql.append(", ");
                    }
                    sql.append('?');
                    params.add(group);
                }
                sql.append("))");
            }
            sql.append(')');
            return rows(connection, sql.toString(), DoltModelStorageRepository::readAclRow, params.toArray());
        });
    }

    @Override
    public Set<String> listAccessibleRepositoryIds(String userId, Set<String> groups) {
        return sessions.connect(connection -> {
            final var params = new ArrayList<Object>();
            params.add(userId);
            final var sql = new StringBuilder(
                    "SELECT DISTINCT repo_id FROM catalog_acl WHERE permission <> 'DENY' AND ((subject_type = 'USER' AND subject_id = ?)");
            if (groups != null && !groups.isEmpty()) {
                sql.append(" OR (subject_type = 'GROUP' AND subject_id IN (");
                int i = 0;
                for (final String group : groups) {
                    if (i++ > 0) {
                        sql.append(", ");
                    }
                    sql.append('?');
                    params.add(group);
                }
                sql.append("))");
            }
            sql.append(')');
            return Set.copyOf(rows(connection, sql.toString(), row -> row.getString(1), params.toArray()));
        });
    }

    @Override
    public void saveAcl(AclEntry entry) {
        sessions.connect(connection -> {
            requireRepository(connection, entry.repoId());
            transaction(connection, tx -> {
                update(tx,
                        "DELETE FROM catalog_acl WHERE repo_id = ? AND subject_type = ? AND subject_id = ? "
                                + "AND scope_type = ? AND model_id <=> ? AND folder_prefix <=> ? AND root_id <=> ?",
                        entry.repoId(), entry.subjectType().name(), entry.subjectId(), entry.scopeType().name(),
                        entry.modelId(), entry.folderPrefix(), entry.rootId());
                insertAcl(tx, entry);
                return null;
            });
            return null;
        });
    }

    @Override
    public boolean deleteAcl(String repoId, String aclId) {
        return sessions.connect(connection -> {
            requireRepository(connection, repoId);
            return transaction(connection, tx -> update(tx, "DELETE FROM catalog_acl WHERE repo_id = ? AND id = ?", repoId, aclId) > 0);
        });
    }

    private static void insertAcl(Connection connection, AclEntry entry) throws SQLException {
        update(connection, "INSERT INTO catalog_acl (id, repo_id, subject_type, subject_id, scope_type, model_id, folder_prefix, root_id, permission) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", entry.id(), entry.repoId(), entry.subjectType().name(), entry.subjectId(),
                entry.scopeType().name(), entry.modelId(), entry.folderPrefix(), entry.rootId(), entry.permission().name());
    }

    private static AclEntry readAclRow(java.sql.ResultSet row) throws java.sql.SQLException {
        return new AclEntry(
                row.getString(1),
                row.getString(2),
                AclSubjectType.valueOf(row.getString(3)),
                row.getString(4),
                AclScope.valueOf(row.getString(5)),
                row.getString(6),
                row.getString(7),
                row.getString(8),
                Permission.valueOf(row.getString(9)));
    }

    @Override
    public List<BranchInfo> listBranches(String repoId) {
        return sessions.connect(connection -> {
            requireRepository(connection, repoId);
            return rows(connection, "SELECT branch_id, name, head_commit_id FROM catalog_branch WHERE repo_id = ? ORDER BY name",
                    row -> new BranchInfo(row.getString(1), row.getString(2), row.getString(3)), repoId);
        });
    }

    @Override
    public BranchCheckout requireCheckout(BranchKey key) {
        return sessions.connect(connection -> requireCheckout(connection, key));
    }

    @Override
    public RevisionSnapshot requireRevision(String repoId, String commitId) {
        return sessions.connect(connection -> {
            requireRepository(connection, repoId);
            final TagRef tag = requireTag(connection, repoId, commitId);
            final NativeLogRow logRow = nativeCommit(connection, tag.hash());
            final var parentIds = new ArrayList<String>(2);
            for (final String parentHash : logRow.parents()) {
                final String parentId = taggedRevisionId(connection, repoId, parentHash);
                if (parentId != null) {
                    parentIds.add(parentId);
                }
            }
            final CommitInfo commit = new CommitInfo(commitId, parentIds.isEmpty() ? null : parentIds.getFirst(), logRow.message(), tag.attributes().time(),
                    tag.attributes().edits(), parentIds);
            final Manifest manifest = readManifestAsOf(connection, tag.hash());
            return new RevisionSnapshot(commit, manifest, tag.hash());
        });
    }

    @Override
    public PageResult<CommitInfo> commitHistory(BranchKey key, int offset, int limit) {
        return sessions.connect(connection -> {
            requireRepository(connection, key.repository());
            final String headId = requireCheckout(connection, key).state().head();
            final String headHash = requireTag(connection, key.repository(), headId).hash();

            final var tagsByHash = new HashMap<String, TagRef>();
            for (final TagRef tag : allRepoTags(connection, key.repository())) {
                tagsByHash.put(tag.hash(), tag);
            }

            final var logRows = rows(connection, "SELECT commit_hash, message, parents FROM DOLT_LOG(?, '--parents')", row -> {
                        final String parents = row.getString(3);
                        final List<String> list = parents == null || parents.isEmpty() ? List.of() : List.of(parents.split(",\\s*"));
                        return new NativeLogRow(row.getString(1), row.getString(2), list);
                    }, headHash);

            final var commits = logRows.stream().filter(entry -> tagsByHash.containsKey(entry.hash())).map(entry -> {
                        final TagRef ref = tagsByHash.get(entry.hash());
                        final List<String> parents = entry.parents().stream().map(tagsByHash::get).filter(Objects::nonNull).map(TagRef::commitId).toList();
                        return new CommitInfo(ref.commitId(), parents.isEmpty() ? null : parents.getFirst(), entry.message(), ref.attributes().time(), ref.attributes().edits(),
                                parents);
                    }).sorted(Comparator.comparing(CommitInfo::time).reversed().thenComparing(CommitInfo::id)).skip(offset).limit(limit + 1L).toList();
            return PageResult.fromFetchedPlusOne(commits, offset, limit);
        });
    }

    @Override
    public Ancestry ancestry(String repoId, String targetCommitId, String sourceCommitId) {
        return sessions.connect(connection -> {
            final String targetHash = requireTag(connection, repoId, targetCommitId).hash();
            final String sourceHash = requireTag(connection, repoId, sourceCommitId).hash();
            final String baseHash = first(connection, "SELECT DOLT_MERGE_BASE(?, ?)", row -> row.getString(1), targetHash, sourceHash);
            if (sourceHash.equals(baseHash)) {
                return new Ancestry(true, sourceCommitId);
            }
            final String baseId = baseHash == null ? null : taggedRevisionId(connection, repoId, baseHash);
            if (baseId == null) {
                throw new ConflictException("These branches have no common ancestor.");
            }
            return new Ancestry(false, baseId);
        });
    }

    @Override
    public Map<RootKey, Map<String, String>> readWorkingBlockPayloads(BranchKey key, Set<RootKey> roots) {
        if (roots.isEmpty()) {
            return Map.of();
        }
        return sessions.connect(connection -> {
            sessions.use(connection, nativeBranch(key));
            return readBlockPayloads(connection, null, roots);
        });
    }

    @Override
    public Map<RootKey, Map<String, String>> readRevisionBlockPayloads(String repoId, String commitId, Set<RootKey> roots) {
        if (roots.isEmpty()) {
            return Map.of();
        }
        return sessions.connect(connection -> {
            final String hash = requireTag(connection, repoId, commitId).hash();
            return readBlockPayloads(connection, hash, roots);
        });
    }

    @Override
    public AstRoot readWorkingRoot(BranchKey key, RootKey rootKey) {
        return sessions.connect(connection -> {
            sessions.use(connection, nativeBranch(key));
            final Manifest.RootBlocks meta = readRootMeta(connection, null, rootKey);
            if (meta == null) {
                throw new NotFoundException("Root was not found in this revision.");
            }
            final Map<RootKey, Map<String, String>> payloads = readBlockPayloads(connection, null, Set.of(rootKey));
            return BlockSnapshots.decode(meta, payloads.getOrDefault(rootKey, Map.of()));
        });
    }

    @Override
    public AstRoot readRevisionRoot(String repoId, String commitId, RootKey rootKey) {
        return sessions.connect(connection -> {
            final String hash = requireTag(connection, repoId, commitId).hash();
            final Manifest.RootBlocks meta = readRootMeta(connection, hash, rootKey);
            if (meta == null) {
                throw new NotFoundException("Root was not found in this revision.");
            }
            final Map<RootKey, Map<String, String>> payloads = readBlockPayloads(connection, hash, Set.of(rootKey));
            return BlockSnapshots.decode(meta, payloads.getOrDefault(rootKey, Map.of()));
        });
    }

    @Override
    public Map<RootKey, AstRoot> readWorkingModelRoots(BranchKey key, String modelId) {
        return sessions.connect(connection -> {
            sessions.use(connection, nativeBranch(key));
            final Manifest manifest = readManifest(connection, null);
            return decodeModelRoots(connection, null, manifest, modelId);
        });
    }

    @Override
    public Map<RootKey, AstRoot> readRevisionModelRoots(String repoId, String commitId, String modelId) {
        return sessions.connect(connection -> {
            final String hash = requireTag(connection, repoId, commitId).hash();
            final Manifest manifest = readManifestAsOf(connection, hash);
            return decodeModelRoots(connection, hash, manifest, modelId);
        });
    }

    @Override
    public Map<RootKey, AstRoot> readAllWorkingRoots(BranchKey key) {
        return sessions.connect(connection -> {
            sessions.use(connection, nativeBranch(key));
            final Manifest manifest = readManifest(connection, null);
            return decodeAllRoots(connection, null, manifest);
        });
    }

    @Override
    public Map<RootKey, AstRoot> readAllRevisionRoots(String repoId, String commitId) {
        return sessions.connect(connection -> {
            final String hash = requireTag(connection, repoId, commitId).hash();
            final Manifest manifest = readManifestAsOf(connection, hash);
            return decodeAllRoots(connection, hash, manifest);
        });
    }

    @Override
    public Manifest readWorkingManifest(BranchKey key) {
        return sessions.connect(connection -> {
            sessions.use(connection, nativeBranch(key));
            return readManifest(connection, null);
        });
    }

    @Override
    public Optional<Receipt> findReceipt(BranchKey key, ReceiptOperation operation, String requestId) {
        return sessions.connect(connection -> Optional.ofNullable(first(connection,
                "SELECT operation, request_id, fingerprint, result_json FROM draft_receipt WHERE repo_id = ? AND branch_id = ? AND operation = ? AND request_id = ?",
                row -> new Receipt(ReceiptOperation.fromWire(row.getString(1)), row.getString(2), row.getString(3), row.getString(4)),
                key.repository(), key.branch(), operation.wire(), requestId)));
    }

    @Override
    public ProjectFeed readChanges(BranchKey key, String epoch, long since) {
        return sessions.connect(connection -> {
            final WorkingCopyState state = requireCheckout(connection, key).state();
            if ((epoch != null && !state.epoch().equals(epoch)) || since > state.revision() || since < state.revision() - RETAINED_BATCHES) {
                return new ProjectFeed(state, List.of(), true);
            }
            if (since == state.revision()) {
                return new ProjectFeed(state, List.of(), false);
            }
            final var batches = rows(connection,
                    "SELECT batch_json FROM draft_feed WHERE repo_id = ? AND branch_id = ? AND epoch = ? AND revision > ? AND revision <= ? ORDER BY revision",
                    row -> JsonCodec.read(row.getString(1), ProjectBatch.class), key.repository(), key.branch(), state.epoch(), since, state.revision());
            return batches.size() == state.revision() - since ? new ProjectFeed(state, batches, false) : new ProjectFeed(state, List.of(), true);
        });
    }

    @Override
    public void provisionRepository(RepositoryInfo repository, BranchCheckout initialBranch, CommitInfo initialCommit, BlockSnapshots.Encoded encoded,
            AclEntry bootstrapAdmin) {
        // The catalog compares repository names using its SQL collation, so serialize the lookup and publication together.
        sessions.withBranchLock(new BranchKey("catalog", "repository-creation"), connection -> {
            if (first(connection, "SELECT id FROM catalog_repository WHERE name = ?", row -> row.getString(1), repository.name()) != null) {
                throw new ConflictException("A repository with this name already exists.");
            }
            final String mainHead = branchHash(connection, DoltSessionManager.MAIN_BRANCH);
            final String nativeBranch = nativeBranch(initialBranch.key());
            execute(connection, "CALL DOLT_BRANCH(?, ?)", nativeBranch, mainHead);

            sessions.use(connection, nativeBranch);
            String commitHash;
            try {
                writeModels(connection, encoded.manifest().models(), Set.of());
                writeEncodedRoots(connection, encoded);
                insertCommitMeta(connection, initialCommit);
                execute(connection, "CALL DOLT_ADD('repo_model', 'repo_root', 'repo_block', 'repo_commit_meta')");
                commitHash = doltCommit(connection, initialCommit.message());
                tagRevision(connection, repository.id(), initialCommit, commitHash);
            } finally {
                sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
            }

            transaction(connection, tx -> {
                update(tx, "INSERT INTO catalog_repository (id, name, default_model_ref) VALUES (?, ?, ?)", repository.id(), repository.name(), repository.defaultModelRef());
                insertBranchCatalog(tx, initialBranch);
                if (bootstrapAdmin != null) {
                    insertAcl(tx, bootstrapAdmin);
                }
                return null;
            });
            return null;
        });
    }

    @Override
    public BranchInfo forkBranch(BranchCheckout initialBranch, String fromCommitId) {
        return sessions.withBranchLock(initialBranch.key(), connection -> {
            requireRepository(connection, initialBranch.key().repository());
            final String existing = first(connection, "SELECT branch_id FROM catalog_branch WHERE repo_id = ? AND LOWER(name) = LOWER(?)", row -> row.getString(1),
                    initialBranch.key().repository(), initialBranch.name());
            if (existing != null) {
                throw new ConflictException("A branch with this name already exists.");
            }
            final String fromHash = requireTag(connection, initialBranch.key().repository(), fromCommitId).hash();
            execute(connection, "CALL DOLT_BRANCH(?, ?)", nativeBranch(initialBranch.key()), fromHash);
            transaction(connection, tx -> {
                insertBranchCatalog(tx, initialBranch);
                return null;
            });
            return initialBranch.branchInfo();
        });
    }

    @Override
    public void deleteBranch(BranchCheckout expected) {
        sessions.withBranchLock(expected.key(), connection -> {
            final BranchKey key = expected.key();
            requireRepository(connection, key.repository());
            checkExpectedCheckout(connection, expected);
            final String nativeName = nativeBranch(key);
            if (branchHash(connection, nativeName) != null) {
                execute(connection, "CALL DOLT_BRANCH('-D', ?)", nativeName);
            }
            transaction(connection, tx -> {
                update(tx, "DELETE FROM draft_feed WHERE repo_id = ? AND branch_id = ?", key.repository(), key.branch());
                update(tx, "DELETE FROM draft_receipt WHERE repo_id = ? AND branch_id = ?", key.repository(), key.branch());
                update(tx, "DELETE FROM catalog_branch WHERE repo_id = ? AND branch_id = ?", key.repository(), key.branch());
                return null;
            });
            return null;
        });
    }

    @Override
    public void saveWorkingChanges(BranchCheckout expected, BranchCheckout next, BlockSnapshots.Encoded encoded, boolean modelsChanged, Receipt receipt, ProjectBatch feed) {

        sessions.withBranchLock(expected.key(), connection -> {
            requireRepository(connection, expected.key().repository());
            checkExpectedCheckout(connection, expected);

            if (modelsChanged && !encoded.roots().isEmpty()) {
                return transaction(connection, tx -> {
                    writeDraft(tx, expected.key(), encoded, true);
                    updateBranchCatalog(tx, next, receipt, feed);
                    return null;
                });
            }
            writeDraft(connection, expected.key(), encoded, modelsChanged);
            return transaction(connection, tx -> {
                updateBranchCatalog(tx, next, receipt, feed);
                return null;
            });
        });
    }

    private void writeDraft(Connection connection, BranchKey key, BlockSnapshots.Encoded encoded, boolean modelsChanged) throws SQLException {
        sessions.use(connection, nativeBranch(key));
        try {
            if (modelsChanged) {
                final var currentModels = readModels(connection, null).keySet();
                writeModels(connection, encoded.manifest().models(), currentModels);
            }
            writeEncodedRoots(connection, encoded);
        } finally {
            sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
        }
    }

    @Override
    public void discardWorkingChanges(BranchCheckout expected, BranchCheckout reset, Receipt receipt) {
        sessions.withBranchLock(expected.key(), connection -> {
            requireRepository(connection, expected.key().repository());
            checkExpectedCheckout(connection, expected);
            sessions.use(connection, nativeBranch(expected.key()));
            try {
                execute(connection, "CALL DOLT_RESET('--hard')");
            } finally {
                sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
            }
            transaction(connection, tx -> {
                updateBranchCatalog(tx, reset, receipt, null);
                return null;
            });
            return null;
        });
    }

    @Override
    public void commitWorkingCopy(BranchCheckout expected, BranchCheckout next, CommitInfo commit, Receipt receipt, ProjectBatch feed, PartialCommit partial) {
        sessions.withBranchLock(expected.key(), connection -> {
            final BranchKey key = expected.key();
            requireRepository(connection, key.repository());
            checkExpectedCheckout(connection, expected);
            final String expectedHeadHash = requireTag(connection, key.repository(), expected.state().head()).hash();
            final String nativeName = nativeBranch(key);
            checkNativeHead(connection, nativeName, expectedHeadHash);

            final RestoreWorking restore = partial == null ? null : RestoreWorking.from(partial.toWorking(), partial.restoreModelsChanged());
            final var intent = new PendingIntent(ReceiptOperation.COMMIT, next, commit, receipt, feed, restore);
            saveIntent(connection, key, intent);

            sessions.use(connection, nativeName);
            String commitHash;
            boolean committed = false;
            try {
                if (partial != null) {
                    applyWorkingSubset(connection, partial.toCandidate().manifest().models(), partial.commitModelsChanged(),
                            partial.toCandidate().roots().values());
                }
                insertCommitMeta(connection, commit);
                execute(connection, "CALL DOLT_ADD('repo_model', 'repo_root', 'repo_block', 'repo_commit_meta')");
                commitHash = doltCommit(connection, commit.message());
                committed = true;
                applyRestore(connection, restore);
                tagRevision(connection, key.repository(), commit, commitHash);
            } catch (Throwable failure) {
                if (!committed && restore != null) {
                    try {
                        applyRestore(connection, restore);
                    } catch (SQLException ignored) {
                    }
                }
                throw failure;
            } finally {
                sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
            }

            transaction(connection, tx -> {
                updateBranchCatalog(tx, next, receipt, feed);
                deleteIntent(tx, key);
                return null;
            });
            return null;
        });
    }

    @Override
    public MergeOutcome mergeBranches(BranchCheckout expectedTarget, BranchKey sourceKey, String sourceHeadCommitId, CommitInfo mergeCommit, BranchCheckout nextTarget,
            Receipt receipt, BiFunction<Manifest, Map<RootKey, Map<String, String>>, MergeCandidate> semanticValidator) {

        return sessions.withBranchLock(expectedTarget.key(), connection -> {
            final BranchKey targetKey = expectedTarget.key();
            requireRepository(connection, targetKey.repository());
            checkExpectedCheckout(connection, expectedTarget);
            final BranchCheckout sourceCheckout = requireCheckout(connection, sourceKey);
            if (!sourceCheckout.state().head().equals(sourceHeadCommitId)) {
                throw new ConflictException("The source branch head changed. Refresh it before merging.");
            }

            final String targetHash = requireTag(connection, targetKey.repository(), expectedTarget.state().head()).hash();
            final String sourceHash = requireTag(connection, targetKey.repository(), sourceHeadCommitId).hash();
            final String baseHash = first(connection, "SELECT DOLT_MERGE_BASE(?, ?)", row -> row.getString(1), targetHash, sourceHash);
            if (sourceHash.equals(baseHash)) {
                final var report = new MergeReport(MergeStatus.ALREADY_MERGED, expectedTarget.state().head(), expectedTarget.state().head(), null, List.of(), List.of(), List.of());
                return new MergeOutcome(true, false, requireRevisionInfo(connection, targetHash, expectedTarget.state().head()), expectedTarget, report, List.of());
            }
            final String baseId = baseHash == null ? null : taggedRevisionId(connection, targetKey.repository(), baseHash);
            if (baseId == null) {
                throw new ConflictException("These branches have no common ancestor.");
            }

            final var targetModels = readModels(connection, targetHash);
            final var sourceModels = readModels(connection, sourceHash);
            final var languageConflicts = checkLanguageCompatibility(targetModels, sourceModels);
            if (!languageConflicts.isEmpty()) {
                final var report = buildReport(connection, MergeStatus.CONFLICTED, baseId, sourceHeadCommitId, expectedTarget.state().head(), baseHash, sourceHash, languageConflicts);
                return new MergeOutcome(false, true, null, null, report, List.of());
            }

            final String nativeTarget = nativeBranch(targetKey);
            checkNativeHead(connection, nativeTarget, targetHash);
            sessions.use(connection, nativeTarget);
            try {
                if (hasWorkingChanges(connection)) {
                    throw new ConflictException("Target branch has uncommitted native Dolt changes.");
                }
                final Integer conflicts = first(connection, "CALL DOLT_MERGE(?, '--no-ff', '--no-commit')", row -> row.getInt("conflicts"), sourceHash);
                if (conflicts != null && conflicts > 0) {
                    final var mergeConflicts = readDoltConflicts(connection);
                    execute(connection, "CALL DOLT_MERGE('--abort')");
                    sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
                    final var report = buildReport(connection, MergeStatus.CONFLICTED, baseId, sourceHeadCommitId, expectedTarget.state().head(), baseHash, sourceHash, mergeConflicts);
                    return new MergeOutcome(false, true, null, null, report, List.of());
                }

                MergeCandidate validated;
                try {
                    final Manifest candidateManifest = readManifest(connection, null);
                    final Map<RootKey, Map<String, String>> candidatePayloads = readBlockPayloads(connection, null, candidateManifest.keys());
                    validated = semanticValidator.apply(candidateManifest, candidatePayloads);
                } catch (RuntimeException | Error failure) {
                    execute(connection, "CALL DOLT_MERGE('--abort')");
                    throw failure;
                }
                if (!validated.conflicts().isEmpty() || !validated.diagnostics().isEmpty()) {
                    execute(connection, "CALL DOLT_MERGE('--abort')");
                    sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
                    final var report = buildReport(
                            connection, MergeStatus.CONFLICTED, baseId, sourceHeadCommitId, expectedTarget.state().head(), baseHash, sourceHash, validated.conflicts());
                    return new MergeOutcome(false, true, null, null, report, validated.diagnostics());
                }

                // Update root summaries computed from validated MPS trees
                for (final var entry : validated.manifest().roots().entrySet()) {
                    for (final var rootEntry : entry.getValue().entrySet()) {
                        final RootSummary summary = rootEntry.getValue().summary();
                        update(connection, "UPDATE repo_root SET folder = ?, label = ?, concept = ? WHERE model_id = ? AND root_id = ?",
                                summary.folder(), summary.label(), summary.concept(), entry.getKey(), rootEntry.getKey());
                    }
                }

                sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
                saveIntent(connection, targetKey, new PendingIntent(ReceiptOperation.MERGE, nextTarget, mergeCommit, receipt, null));
                sessions.use(connection, nativeTarget);

                insertCommitMeta(connection, mergeCommit);
                execute(connection, "CALL DOLT_ADD('repo_model', 'repo_root', 'repo_block', 'repo_commit_meta')");
                final String mergedHash = doltCommit(connection, mergeCommit.message());
                tagRevision(connection, targetKey.repository(), mergeCommit, mergedHash);

                sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
                final MergeReport report = buildReport(connection, MergeStatus.MERGED, expectedTarget.state().head(), mergeCommit.id(), null, targetHash, mergedHash, List.of());
                final var finalReceipt = new Receipt(
                        receipt.operation(), receipt.id(), receipt.fingerprint(), JsonCodec.write(new MergedReceiptPayload(mergeCommit, nextTarget.state(), report)));
                transaction(connection, tx -> {
                    updateBranchCatalog(tx, nextTarget, finalReceipt, null);
                    deleteIntent(tx, targetKey);
                    return null;
                });
                return new MergeOutcome(false, false, mergeCommit, nextTarget, report, List.of());
            } finally {
                sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
            }
        });
    }

    public record MergedReceiptPayload(
            CommitInfo commit,
            WorkingCopyState state,
            MergeReport report) {
    }

    @Override
    public void upgradeBranch(BranchCheckout expected, BranchCheckout next, CommitInfo upgradeCommit, BlockSnapshots.Encoded encoded, Receipt receipt) {

        sessions.withBranchLock(expected.key(), connection -> {
            final BranchKey key = expected.key();
            requireRepository(connection, key.repository());
            checkExpectedCheckout(connection, expected);
            final String expectedHeadHash = requireTag(connection, key.repository(), expected.state().head()).hash();
            final String nativeName = nativeBranch(key);
            checkNativeHead(connection, nativeName, expectedHeadHash);

            saveIntent(connection, key, new PendingIntent(ReceiptOperation.UPGRADE, next, upgradeCommit, receipt, null));

            sessions.use(connection, nativeName);
            try {
                final var currentModels = readModels(connection, null).keySet();
                writeModels(connection, encoded.manifest().models(), currentModels);
                writeEncodedRoots(connection, encoded);
                insertCommitMeta(connection, upgradeCommit);
                execute(connection, "CALL DOLT_ADD('repo_model', 'repo_root', 'repo_block', 'repo_commit_meta')");
                final String commitHash = doltCommit(connection, upgradeCommit.message());
                tagRevision(connection, key.repository(), upgradeCommit, commitHash);
            } finally {
                sessions.use(connection, DoltSessionManager.MAIN_BRANCH);
            }

            transaction(connection, tx -> {
                updateBranchCatalog(tx, next, receipt, null);
                deleteIntent(tx, key);
                return null;
            });
            return null;
        });
    }

    private static List<MergeConflict> checkLanguageCompatibility(Map<String, ModelInfo> target, Map<String, ModelInfo> source) {
        final var targetVersions = new TreeMap<String, Set<LanguageVersion>>();
        target.values().forEach(m -> m.languages().forEach((p, v) -> targetVersions.computeIfAbsent(p, ignored -> new HashSet<>()).add(v)));
        final var sourceVersions = new TreeMap<String, Set<LanguageVersion>>();
        source.values().forEach(m -> m.languages().forEach((p, v) -> sourceVersions.computeIfAbsent(p, ignored -> new HashSet<>()).add(v)));

        final var conflicts = new ArrayList<MergeConflict>();
        for (final String provider : sourceVersions.keySet()) {
            final var ours = targetVersions.get(provider);
            final var theirs = sourceVersions.get(provider);
            if (ours == null || ours.equals(theirs)) {
                continue;
            }
            source.values().stream().filter(m -> m.languages().containsKey(provider)).forEach(m -> conflicts.add(new MergeConflict(null, null,
                            "Branches use incompatible " + provider + " language or dependency versions. Upgrade both branches to matching releases and retry.", m.id())));
        }
        return conflicts;
    }

    private List<MergeConflict> readDoltConflicts(Connection connection) throws SQLException {
        final var conflicts = new ArrayList<MergeConflict>();
        rows(connection, "SELECT COALESCE(our_model_id, their_model_id, base_model_id) FROM dolt_conflicts_repo_model", row -> row.getString(1))
                .forEach(modelId -> conflicts.add(new MergeConflict(null, null, "Conflicting changes to model metadata.", modelId)));
        rows(connection, "SELECT COALESCE(our_model_id, their_model_id, base_model_id), COALESCE(our_root_id, their_root_id, base_root_id) FROM dolt_conflicts_repo_root",
                row -> Map.entry(row.getString(1), row.getString(2)))
                .forEach(pair -> conflicts.add(new MergeConflict(pair.getValue(), null, "Conflicting changes to root metadata or presence.", pair.getKey())));
        rows(connection,
                "SELECT COALESCE(our_model_id, their_model_id, base_model_id), COALESCE(our_root_id, their_root_id, base_root_id), "
                        + "COALESCE(our_anchor_id, their_anchor_id, base_anchor_id) FROM dolt_conflicts_repo_block",
                row -> new MergeConflict(row.getString(2), row.getString(3), "Conflicting changes to block " + row.getString(3) + ".", row.getString(1))).forEach(conflicts::add);
        if (conflicts.isEmpty()) {
            conflicts.add(new MergeConflict(null, null, "Conflicting changes detected by Dolt merge.", null));
        }
        return conflicts;
    }

    private MergeReport buildReport(Connection connection, MergeStatus status, String beforeId, String afterId, String targetId, String beforeHash, String afterHash,
            List<MergeConflict> conflicts) throws SQLException {

        final var modelDiffs = rows(connection, "SELECT diff_type, from_model_id, to_model_id, from_model_name, to_model_name FROM DOLT_DIFF(?, ?, 'repo_model')", row -> {
                    final DoltDiffType diffType = DoltDiffType.fromSql(row.getString(1));
                    final boolean deleted = diffType == DoltDiffType.REMOVED;
                    final String modelId = deleted ? row.getString(2) : row.getString(3);
                    final String name = deleted ? row.getString(4) : row.getString(5);
                    return new MergeModelChange(modelId, name, diffType.mergeKind);
                }, beforeHash, afterHash);

        final var rootDiffs = rows(connection,
                """
                        SELECT diff_type, from_model_id, to_model_id, from_root_id, to_root_id,
                               from_folder, to_folder, from_label, to_label, from_concept, to_concept
                        FROM DOLT_DIFF(?, ?, 'repo_root')
                        """,
                row -> {
                    final DoltDiffType diffType = DoltDiffType.fromSql(row.getString(1));
                    final boolean deleted = diffType == DoltDiffType.REMOVED;
                    final String modelId = deleted ? row.getString(2) : row.getString(3);
                    final String rootId = deleted ? row.getString(4) : row.getString(5);
                    final String folder = deleted ? row.getString(6) : row.getString(7);
                    final String label = deleted ? row.getString(8) : row.getString(9);
                    final String concept = deleted ? row.getString(10) : row.getString(11);
                    return new MergeRootChange(new RootSummary(rootId, folder, label, concept), diffType.mergeKind, modelId);
                }, beforeHash, afterHash);

        final var orderedRoots = rootDiffs.stream().sorted(Comparator.comparing((MergeRootChange c) -> c.root().folder()).thenComparing(c -> c.root().label())
                        .thenComparing(c -> c.root().id()).thenComparing(c -> Objects.toString(c.model(), ""))).toList();

        final var orderedConflicts = conflicts.stream().sorted(Comparator.comparing((MergeConflict c) -> Objects.toString(c.model(), ""))
                        .thenComparing(c -> Objects.toString(c.root(), "")).thenComparing(c -> Objects.toString(c.node(), "")).thenComparing(MergeConflict::message)).toList();

        return new MergeReport(status, beforeId, afterId, targetId, orderedRoots, orderedConflicts, modelDiffs);
    }

    private static RepositoryInfo requireRepository(Connection connection, String repoId) throws SQLException {
        final RepositoryInfo repo = first(connection, "SELECT id, name, default_model_ref FROM catalog_repository WHERE id = ?",
                row -> new RepositoryInfo(row.getString(1), row.getString(2), row.getString(3)), repoId);
        if (repo == null) {
            throw new NotFoundException("Repository was not found.");
        }
        return repo;
    }

    private static BranchCheckout requireCheckout(Connection connection, BranchKey key) throws SQLException {
        final BranchCheckout checkout = first(connection,
                "SELECT name, head_commit_id, sequence_no, published_at, state_json, root_versions_json FROM catalog_branch WHERE repo_id = ? AND branch_id = ?",
                row -> new BranchCheckout(key, row.getString(1), row.getLong(3), JsonCodec.read(row.getString(5), WorkingCopyState.class), Manifest.empty(), row.getLong(4),
                        JsonCodec.read(row.getString(6), ROOT_VERSIONS_MAP)), key.repository(), key.branch());
        if (checkout == null) {
            throw new NotFoundException("Branch was not found.");
        }
        return checkout;
    }

    private static void checkExpectedCheckout(Connection connection, BranchCheckout expected) throws SQLException {
        final BranchCheckout current = requireCheckout(connection, expected.key());
        if (current.sequence() != expected.sequence() || !current.state().equals(expected.state())) {
            throw new ConflictException("The working copy changed while saving. Refresh it or retry the same request.");
        }
    }

    private static TagRef requireTag(Connection connection, String repoId, String commitId) throws SQLException {
        final TagRef tag = first(connection, "SELECT tag_hash, message FROM dolt_tags WHERE tag_name = ?",
                row -> new TagRef(commitId, row.getString(1), JsonCodec.read(row.getString(2), TagAttributes.class)), tagPrefix(repoId) + commitId);
        if (tag == null) {
            throw new NotFoundException("Commit was not found.");
        }
        return tag;
    }

    private static List<TagRef> allRepoTags(Connection connection, String repoId) throws SQLException {
        final String prefix = tagPrefix(repoId);
        return rows(connection, "SELECT tag_name, tag_hash, message FROM dolt_tags WHERE tag_name LIKE ?",
                row -> new TagRef(row.getString(1).substring(prefix.length()), row.getString(2), JsonCodec.read(row.getString(3), TagAttributes.class)), prefix + "%");
    }

    private static String taggedRevisionId(Connection connection, String repoId, String hash) throws SQLException {
        final String prefix = tagPrefix(repoId);
        return first(connection, "SELECT tag_name FROM dolt_tags WHERE tag_hash = ? AND tag_name LIKE ?", row -> row.getString(1).substring(prefix.length()), hash, prefix + "%");
    }

    private static void tagRevision(Connection connection, String repoId, CommitInfo commit, String hash) throws SQLException {
        final String name = tagPrefix(repoId) + commit.id();
        final String existing = first(connection, "SELECT tag_hash FROM dolt_tags WHERE tag_name = ?", row -> row.getString(1), name);
        if (existing != null) {
            if (!hash.equals(existing)) {
                throw new ConflictException("The Dolt revision tag points to a different commit.");
            }
            return;
        }
        final String attributes = JsonCodec.write(new TagAttributes(commit.time(), commit.edits()));
        final Integer status = first(connection, "CALL DOLT_TAG('-m', ?, '--author', ?, ?, ?)", row -> row.getInt(1), attributes, AUTHOR, name, hash);
        if (!Integer.valueOf(0).equals(status)) {
            throw new SQLException("Dolt could not record revision tag " + name);
        }
    }

    private static CommitInfo requireRevisionInfo(Connection connection, String hash, String commitId) throws SQLException {
        final NativeLogRow log = nativeCommit(connection, hash);
        final var meta = first(connection, "SELECT commit_time, edits_count, parents_json FROM repo_commit_meta AS OF ? WHERE commit_id = ?",
                row -> new CommitInfo(commitId, null, log.message(), row.getString(1), row.getInt(2), JsonCodec.read(row.getString(3), STRING_LIST)), hash, commitId);
        if (meta != null) {
            final List<String> parents = meta.parents();
            return new CommitInfo(commitId, parents.isEmpty() ? null : parents.getFirst(), meta.message(), meta.time(), meta.edits(), parents);
        }
        throw new SQLException("Missing commit metadata for " + commitId);
    }

    private static NativeLogRow nativeCommit(Connection connection, String hash) throws SQLException {
        final NativeLogRow row = first(connection, "SELECT commit_hash, message, parents FROM DOLT_LOG(?, '--parents') LIMIT 1", rs -> {
                    final String parents = rs.getString(3);
                    return new NativeLogRow(rs.getString(1), rs.getString(2), parents == null || parents.isEmpty() ? List.of() : List.of(parents.split(",\\s*")));
                }, hash);
        if (row == null) {
            throw new SQLException("Dolt commit not found: " + hash);
        }
        return row;
    }

    private static Manifest readManifestAsOf(Connection connection, String hash) throws SQLException {
        return readManifest(connection, hash);
    }

    private static Manifest readManifest(Connection connection, String asOfHash) throws SQLException {
        final var models = readModels(connection, asOfHash);
        final String sql = asOfHash == null ? "SELECT model_id, root_id, folder, label, concept, anchors_json FROM repo_root"
                : "SELECT model_id, root_id, folder, label, concept, anchors_json FROM repo_root AS OF ?";
        final var roots = new TreeMap<String, Map<String, Manifest.RootBlocks>>();
        final var list = asOfHash == null ? rows(connection, sql, DoltModelStorageRepository::rootRow) : rows(connection, sql, DoltModelStorageRepository::rootRow, asOfHash);
        for (final var entry : list) {
            roots.computeIfAbsent(entry.getKey().model(), ignored -> new TreeMap<>()).put(entry.getKey().node(), entry.getValue());
        }
        return new Manifest(models, roots);
    }

    private static Map<String, ModelInfo> readModels(Connection connection, String asOfHash) throws SQLException {
        final String sql = asOfHash == null ? "SELECT model_id, reference, module_name, model_name, imports_json, languages_json FROM repo_model"
                : "SELECT model_id, reference, module_name, model_name, imports_json, languages_json FROM repo_model AS OF ?";
        final var list = asOfHash == null ? rows(connection, sql, DoltModelStorageRepository::modelRow) : rows(connection, sql, DoltModelStorageRepository::modelRow, asOfHash);
        final var map = new TreeMap<String, ModelInfo>();
        list.forEach(model -> map.put(model.id(), model));
        return map;
    }

    private static ModelInfo modelRow(java.sql.ResultSet row) throws SQLException {
        return new ModelInfo(row.getString(1), row.getString(2), row.getString(3), row.getString(4), JsonCodec.read(row.getString(5), STRING_LIST),
                JsonCodec.read(row.getString(6), LANG_MAP));
    }

    private static Map.Entry<RootKey, Manifest.RootBlocks> rootRow(java.sql.ResultSet row) throws SQLException {
        final String modelId = row.getString(1);
        final String rootId = row.getString(2);
        final var summary = new RootSummary(rootId, row.getString(3), row.getString(4), row.getString(5));
        final var anchors = JsonCodec.read(row.getString(6), STRING_MAP);
        return Map.entry(new RootKey(modelId, rootId), new Manifest.RootBlocks(summary, anchors));
    }

    private static Manifest.RootBlocks readRootMeta(Connection connection, String asOfHash, RootKey key) throws SQLException {
        final String sql = asOfHash == null ? "SELECT model_id, root_id, folder, label, concept, anchors_json FROM repo_root WHERE model_id = ? AND root_id = ?"
                : "SELECT model_id, root_id, folder, label, concept, anchors_json FROM repo_root AS OF ? WHERE model_id = ? AND root_id = ?";
        final var entry = asOfHash == null ? first(connection, sql, DoltModelStorageRepository::rootRow, key.model(), key.node())
                : first(connection, sql, DoltModelStorageRepository::rootRow, asOfHash, key.model(), key.node());
        return entry == null ? null : entry.getValue();
    }

    private static Map<RootKey, Map<String, String>> readBlockPayloads(Connection connection, String asOfHash, Set<RootKey> roots) throws SQLException {
        final var result = new HashMap<RootKey, Map<String, String>>();
        final var keys = List.copyOf(roots);
        for (int offset = 0; offset < keys.size(); offset += PARAM_BATCH / 2) {
            final var batch = keys.subList(offset, Math.min(keys.size(), offset + PARAM_BATCH / 2));
            final String tupleClause = String.join(", ", java.util.Collections.nCopies(batch.size(), "(?, ?)"));
            final String sql = asOfHash == null ? "SELECT model_id, root_id, anchor_id, payload FROM repo_block WHERE (model_id, root_id) IN (" + tupleClause + ")"
                    : "SELECT model_id, root_id, anchor_id, payload FROM repo_block AS OF ? WHERE (model_id, root_id) IN (" + tupleClause + ")";
            final var args = new ArrayList<Object>(1 + batch.size() * 2);
            if (asOfHash != null) {
                args.add(asOfHash);
            }
            for (final var key : batch) {
                args.add(key.model());
                args.add(key.node());
            }
            rows(connection, sql, row -> {
                final var key = new RootKey(row.getString(1), row.getString(2));
                result.computeIfAbsent(key, ignored -> new TreeMap<>()).put(row.getString(3), row.getString(4));
                return null;
            }, args.toArray());
        }
        return result;
    }

    private static Map<RootKey, AstRoot> decodeModelRoots(Connection connection, String asOfHash, Manifest manifest, String modelId) throws SQLException {
        final var modelRoots = manifest.roots(modelId);
        if (modelRoots.isEmpty()) {
            return Map.of();
        }
        final var keys = modelRoots.keySet().stream().map(id -> new RootKey(modelId, id)).collect(java.util.stream.Collectors.toSet());
        final var payloads = readBlockPayloads(connection, asOfHash, keys);
        final var decoded = new TreeMap<RootKey, AstRoot>();
        for (final var entry : modelRoots.entrySet()) {
            final var key = new RootKey(modelId, entry.getKey());
            decoded.put(key, BlockSnapshots.decode(entry.getValue(), payloads.getOrDefault(key, Map.of())));
        }
        return decoded;
    }

    private static Map<RootKey, AstRoot> decodeAllRoots(Connection connection, String asOfHash, Manifest manifest) throws SQLException {
        final var keys = manifest.keys();
        if (keys.isEmpty()) {
            return Map.of();
        }
        final var payloads = readBlockPayloads(connection, asOfHash, keys);
        final var decoded = new TreeMap<RootKey, AstRoot>();
        for (final var key : keys) {
            decoded.put(key, BlockSnapshots.decode(manifest.root(key), payloads.getOrDefault(key, Map.of())));
        }
        return decoded;
    }

    private static void writeModels(Connection connection, Map<String, ModelInfo> nextModels, Set<String> previousIds) throws SQLException {
        for (final String removed : previousIds) {
            if (!nextModels.containsKey(removed)) {
                update(connection, "DELETE FROM repo_block WHERE model_id = ?", removed);
                update(connection, "DELETE FROM repo_root WHERE model_id = ?", removed);
                update(connection, "DELETE FROM repo_model WHERE model_id = ?", removed);
            }
        }
        if (nextModels.isEmpty()) {
            return;
        }
        final String sql = """
                REPLACE INTO repo_model (model_id, reference, module_name, model_name, imports_json, languages_json)
                VALUES (?, ?, ?, ?, ?, ?)
                """;
        try (final var statement = connection.prepareStatement(sql)) {
            for (final ModelInfo info : nextModels.values()) {
                statement.setString(1, info.id());
                statement.setString(2, info.reference());
                statement.setString(3, info.module());
                statement.setString(4, info.name());
                statement.setString(5, JsonCodec.write(info.imports()));
                statement.setString(6, JsonCodec.write(info.languages()));
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private static void applyRestore(Connection connection, RestoreWorking restore) throws SQLException {
        if (restore == null) {
            return;
        }
        applyWorkingSubset(connection, restore.models(), restore.modelsChanged(), restore.roots());
    }

    private static void applyWorkingSubset(Connection connection, Map<String, ModelInfo> models, boolean modelsChanged,
            Collection<BlockSnapshots.EncodedRoot> roots) throws SQLException {
        if (modelsChanged) {
            final var currentModels = readModels(connection, null).keySet();
            writeModels(connection, models, currentModels);
        }
        writeEncodedRoots(connection, roots);
    }

    private static void writeEncodedRoots(Connection connection, BlockSnapshots.Encoded encoded) throws SQLException {
        writeEncodedRoots(connection, encoded.roots().values());
    }

    private static void writeEncodedRoots(Connection connection, Collection<BlockSnapshots.EncodedRoot> roots) throws SQLException {
        for (final var root : roots) {
            final RootKey key = root.key();
            if (root.deleted()) {
                update(connection, "DELETE FROM repo_block WHERE model_id = ? AND root_id = ?", key.model(), key.node());
                update(connection, "DELETE FROM repo_root WHERE model_id = ? AND root_id = ?", key.model(), key.node());
                continue;
            }
            final RootSummary summary = root.summary();
            update(connection, "REPLACE INTO repo_root (model_id, root_id, folder, label, concept, anchors_json) VALUES (?, ?, ?, ?, ?, ?)",
                    key.model(), key.node(), summary.folder(), summary.label(), summary.concept(), JsonCodec.write(root.anchors()));

            if (root.anchors().isEmpty()) {
                update(connection, "DELETE FROM repo_block WHERE model_id = ? AND root_id = ?", key.model(), key.node());
            } else {
                final var args = new ArrayList<Object>(2 + root.anchors().size());
                args.add(key.model());
                args.add(key.node());
                args.addAll(root.anchors().keySet());
                update(connection, "DELETE FROM repo_block WHERE model_id = ? AND root_id = ? AND anchor_id NOT IN (" + placeholders(root.anchors().size()) + ")", args.toArray());
            }

            if (!root.changedPayloads().isEmpty()) {
                final String sql = "REPLACE INTO repo_block (model_id, root_id, anchor_id, payload) VALUES (?, ?, ?, ?)";
                try (final var statement = connection.prepareStatement(sql)) {
                    for (final var block : root.changedPayloads().entrySet()) {
                        statement.setString(1, key.model());
                        statement.setString(2, key.node());
                        statement.setString(3, block.getKey());
                        statement.setString(4, block.getValue());
                        statement.addBatch();
                    }
                    statement.executeBatch();
                }
            }
        }
    }

    private static void insertCommitMeta(Connection connection, CommitInfo commit) throws SQLException {
        update(connection, "REPLACE INTO repo_commit_meta (commit_id, message, commit_time, edits_count, parents_json) VALUES (?, ?, ?, ?, ?)",
                commit.id(), commit.message(), commit.time(), commit.edits(), JsonCodec.write(commit.parents()));
    }

    private static void insertBranchCatalog(Connection connection, BranchCheckout branch) throws SQLException {
        update(connection,
                """
                        INSERT INTO catalog_branch (repo_id, branch_id, name, head_commit_id, sequence_no, published_at, state_json, root_versions_json)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                branch.key().repository(), branch.key().branch(), branch.name(), branch.state().head(), branch.sequence(), branch.publishedAt(), JsonCodec.write(branch.state()),
                JsonCodec.write(branch.rootVersions()));
    }

    private static void updateBranchCatalog(Connection connection, BranchCheckout next, Receipt receipt, ProjectBatch feed) throws SQLException {
        final BranchKey key = next.key();
        final WorkingCopyState state = next.state();
        update(connection,
                """
                        UPDATE catalog_branch
                        SET head_commit_id = ?, sequence_no = ?, published_at = ?, state_json = ?, root_versions_json = ?
                        WHERE repo_id = ? AND branch_id = ?
                        """,
                state.head(), next.sequence(), next.publishedAt(), JsonCodec.write(state), JsonCodec.write(next.rootVersions()), key.repository(), key.branch());
        if (feed != null) {
            update(connection, "REPLACE INTO draft_feed (repo_id, branch_id, epoch, revision, batch_json) VALUES (?, ?, ?, ?, ?)",
                    key.repository(), key.branch(), state.epoch(), state.revision(), JsonCodec.write(feed));
        }
        update(connection, "DELETE FROM draft_feed WHERE repo_id = ? AND branch_id = ? AND (epoch <> ? OR revision <= ?)",
                key.repository(), key.branch(), state.epoch(), state.revision() - RETAINED_BATCHES);
        if (receipt != null) {
            saveReceipt(connection, next, receipt);
        }
    }

    private static void saveReceipt(Connection connection, BranchCheckout next, Receipt receipt) throws SQLException {
        final BranchKey key = next.key();
        update(connection,
                """
                        REPLACE INTO draft_receipt (repo_id, branch_id, operation, request_id, sequence_no, fingerprint, result_json)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                key.repository(), key.branch(), receipt.operation().wire(), receipt.id(), next.sequence(), receipt.fingerprint(), receipt.resultJson());
        final Long earliest = first(connection,
                "SELECT sequence_no FROM draft_receipt WHERE repo_id = ? AND branch_id = ? AND operation = ? ORDER BY sequence_no DESC LIMIT 1 OFFSET " + (RETAINED_BATCHES - 1),
                row -> row.getLong(1), key.repository(), key.branch(), receipt.operation().wire());
        if (earliest != null) {
            update(connection, "DELETE FROM draft_receipt WHERE repo_id = ? AND branch_id = ? AND operation = ? AND sequence_no < ?",
                    key.repository(), key.branch(), receipt.operation().wire(), earliest);
        }
    }

    private static void saveIntent(Connection connection, BranchKey key, PendingIntent intent) throws SQLException {
        update(connection, "REPLACE INTO publication_intent (repo_id, branch_id, intent_json) VALUES (?, ?, ?)", key.repository(), key.branch(), JsonCodec.write(intent));
    }

    private static void deleteIntent(Connection connection, BranchKey key) throws SQLException {
        update(connection, "DELETE FROM publication_intent WHERE repo_id = ? AND branch_id = ?", key.repository(), key.branch());
    }

    private static void checkNativeHead(Connection connection, String nativeBranch, String expectedHash) throws SQLException {
        final String actual = branchHash(connection, nativeBranch);
        if (!Objects.equals(actual, expectedHash)) {
            throw new ConflictException("Native Dolt branch head changed for " + nativeBranch + ". Reconcile it before retrying.");
        }
    }

    private static boolean hasWorkingChanges(Connection connection) throws SQLException {
        return first(connection, "SELECT 1 FROM dolt_status LIMIT 1", row -> row.getInt(1)) != null || isMerging(connection);
    }

    private static boolean isMerging(Connection connection) throws SQLException {
        return Boolean.TRUE.equals(first(connection, "SELECT is_merging FROM dolt_merge_status", row -> row.getBoolean(1)));
    }

    private static String branchHash(Connection connection, String branchName) throws SQLException {
        return first(connection, "SELECT hash FROM dolt_branches WHERE name = ?", row -> row.getString(1), branchName);
    }

    private static String doltCommit(Connection connection, String message) throws SQLException {
        return first(connection, "CALL DOLT_COMMIT('-m', ?, '--author', ?)", row -> row.getString(1), message, AUTHOR);
    }

    private static String nativeBranch(BranchKey key) {
        return "mps/" + key.repository() + "/" + key.branch();
    }

    private static String tagPrefix(String repoId) {
        return "mps/revisions/" + repoId + "/";
    }
}
