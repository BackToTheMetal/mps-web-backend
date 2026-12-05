package org.mps.server.service;

import static org.mps.server.model.ValidationSupport.*;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.mps.server.model.AccessDeniedException;
import org.mps.server.model.AccessPrincipal;
import org.mps.server.model.AclEntry;
import org.mps.server.model.AclScope;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.NotFoundException;
import org.mps.server.model.Permission;
import org.mps.server.model.PrincipalProvider;
import org.mps.server.repository.ModelStorageRepository;
import org.mps.server.rest.dto.AclEntryDto;
import org.mps.server.rest.dto.AclGrantRequestDto;
import org.mps.server.rest.dto.AclScopeTypeDto;
import org.mps.server.rest.dto.AclSubjectTypeDto;
import org.mps.server.rest.dto.PermissionLevelDto;
import org.springframework.stereotype.Service;

/**
 * Resolves hierarchical {@code REPOSITORY -> MODEL -> FOLDER -> ROOT} permissions from {@code catalog_acl}.
 */
@Service
public class AuthorizationService {
    private static final PrincipalProvider DISABLED_PRINCIPAL = new PrincipalProvider() {
        @Override
        public boolean enabled() {
            return false;
        }

        @Override
        public AccessPrincipal currentPrincipal() {
            return AccessPrincipal.SYSTEM;
        }
    };

    private final ModelStorageRepository store;
    private final PrincipalProvider principals;

    public AuthorizationService(ModelStorageRepository store, PrincipalProvider principals) {
        this.store = Objects.requireNonNull(store, "store");
        this.principals = principals == null ? DISABLED_PRINCIPAL : principals;
    }

    public static AuthorizationService disabled(ModelStorageRepository store) {
        return new AuthorizationService(store, DISABLED_PRINCIPAL);
    }

    public boolean enabled() {
        return principals.enabled();
    }

    public AccessPrincipal currentPrincipal() {
        return principals.currentPrincipal();
    }

    public Set<String> accessibleRepositories() {
        if (!enabled()) {
            return Set.of();
        }
        final AccessPrincipal principal = currentPrincipal();
        final Set<String> candidates = store.listAccessibleRepositoryIds(principal.id(), principal.groups());
        final var allowed = new java.util.LinkedHashSet<String>(candidates.size());
        for (final String repoId : candidates) {
            final List<AclEntry> entries = store.findPrincipalAcls(repoId, principal.id(), principal.groups());
            if (resolvePermission(entries, null, null, null).allows(Permission.READ)
                    || entries.stream().anyMatch(e -> e.scopeType() != AclScope.REPOSITORY && e.permission().allows(Permission.READ))) {
                allowed.add(repoId);
            }
        }
        return Set.copyOf(allowed);
    }

    /**
     * Seeds an initial repository-level {@code ADMIN} ACL entry for the configured admin group
     * when provisioning a repository that does not yet have any ACL rules.
     */
    public void seedBootstrapAdmin(String repoId) {
        final String adminGroup = principals.adminGroup();
        if (adminGroup == null || adminGroup.isBlank()) {
            return;
        }
        if (store.listRepositoryAcls(repoId).isEmpty()) {
            final String id = deterministicAclId(repoId, org.mps.server.model.AclSubjectType.GROUP.name(), adminGroup,
                    AclScope.REPOSITORY.name(), null, null, null);
            store.saveAcl(new AclEntry(
                    id,
                    repoId,
                    org.mps.server.model.AclSubjectType.GROUP,
                    adminGroup,
                    AclScope.REPOSITORY,
                    null,
                    null,
                    null,
                    Permission.ADMIN));
        }
    }

    public boolean canRead(String repoId, String modelId, String folder, String rootId) {
        if (!enabled()) {
            return true;
        }
        return effectivePermission(repoId, modelId, folder, rootId).allows(Permission.READ);
    }

    public void requireRepository(String repoId, Permission required) {
        if (!enabled()) {
            return;
        }
        requireEffective(repoId, null, null, null, required, "repository " + repoId);
    }

    public void requireModel(String repoId, String modelId, Permission required) {
        if (!enabled()) {
            return;
        }
        requireEffective(repoId, modelId, null, null, required, "model " + modelId);
    }

    public void requireRoot(String repoId, String modelId, String folder, String rootId, Permission required) {
        if (!enabled()) {
            return;
        }
        requireEffective(repoId, modelId, folder, rootId, required, "root " + rootId);
    }

    public Permission effectivePermission(String repoId, String modelId, String folder, String rootId) {
        return forRepository(repoId).effectivePermission(modelId, folder, rootId);
    }

    /**
     * Loads the current principal's ACL rows for {@code repoId} once so callers can evaluate multiple
     * models, folders, and roots in a request without repeated database queries.
     */
    public RepositoryAcl forRepository(String repoId) {
        if (!enabled()) {
            return RepositoryAcl.ALLOW_ALL;
        }
        final AccessPrincipal principal = currentPrincipal();
        return new RepositoryAcl(repoId, store.findPrincipalAcls(repoId, principal.id(), principal.groups()));
    }

    public static final class RepositoryAcl {
        private static final RepositoryAcl ALLOW_ALL = new RepositoryAcl(null, null);

        private final String repoId;
        private final List<AclEntry> entries;

        private RepositoryAcl(String repoId, List<AclEntry> entries) {
            this.repoId = repoId;
            this.entries = entries;
        }

        public boolean canRead(String modelId, String folder, String rootId) {
            return entries == null || effectivePermission(modelId, folder, rootId).allows(Permission.READ);
        }

        public void requireRepository(Permission required) {
            requireEffective(null, null, null, required, "repository " + repoId);
        }

        public void requireModel(String modelId, Permission required) {
            requireEffective(modelId, null, null, required, "model " + modelId);
        }

        public void requireRoot(String modelId, String folder, String rootId, Permission required) {
            requireEffective(modelId, folder, rootId, required, "root " + rootId);
        }

        public Permission effectivePermission(String modelId, String folder, String rootId) {
            return entries == null ? Permission.ADMIN : resolvePermission(entries, modelId, folder, rootId);
        }

        private void requireEffective(String modelId, String folder, String rootId, Permission required, String targetLabel) {
            if (entries == null) {
                return;
            }
            final Permission actual = effectivePermission(modelId, folder, rootId);
            if (!actual.allows(required)) {
                throw new AccessDeniedException(required + " permission is required for " + targetLabel + ".");
            }
        }
    }

    public static Permission resolvePermission(List<AclEntry> entries, String modelId, String folder, String rootId) {
        if (entries == null || entries.isEmpty()) {
            return Permission.DENY;
        }
        final String normalizedFolder = normalizeFolder(folder);
        int bestTier = -1;
        Permission best = Permission.DENY;
        boolean deniedAtTier = false;

        for (final AclEntry entry : entries) {
            final int tier = matchSpecificity(entry, modelId, normalizedFolder, rootId);
            if (tier < 0) {
                continue;
            }
            if (tier > bestTier) {
                bestTier = tier;
                best = entry.permission();
                deniedAtTier = entry.permission() == Permission.DENY;
            } else if (tier == bestTier) {
                if (entry.permission() == Permission.DENY) {
                    deniedAtTier = true;
                    best = Permission.DENY;
                } else if (!deniedAtTier) {
                    best = best.max(entry.permission());
                }
            }
        }
        return bestTier < 0 ? Permission.DENY : best;
    }

    public List<AclEntryDto> listPermissions(String repo) {
        final String repoId = uuid(repo, "repository ID");
        requireRepository(repoId, Permission.ADMIN);
        return store.listRepositoryAcls(repoId).stream().map(AuthorizationService::toDto).toList();
    }

    public AclEntryDto upsertPermission(String repo, AclGrantRequestDto request) {
        final String repoId = uuid(repo, "repository ID");
        requireRepository(repoId, Permission.ADMIN);
        final AclEntry entry = validateAndBuild(repoId, request);
        store.saveAcl(entry);
        return toDto(entry);
    }

    public void deletePermission(String repo, String aclId) {
        final String repoId = uuid(repo, "repository ID");
        final String id = uuid(aclId, "ACL ID");
        requireRepository(repoId, Permission.ADMIN);
        if (!store.deleteAcl(repoId, id)) {
            throw new NotFoundException("Permission entry was not found.");
        }
    }

    private void requireEffective(String repoId, String modelId, String folder, String rootId, Permission required, String targetLabel) {
        final Permission actual = effectivePermission(repoId, modelId, folder, rootId);
        if (!actual.allows(required)) {
            throw new AccessDeniedException(required + " permission is required for " + targetLabel + ".");
        }
    }

    private static int matchSpecificity(AclEntry entry, String modelId, String normalizedFolder, String rootId) {
        return switch (entry.scopeType()) {
            case REPOSITORY -> 100;
            case MODEL -> modelId != null && Objects.equals(entry.modelId(), modelId) ? 200 : -1;
            case FOLDER -> {
                if (modelId == null || !Objects.equals(entry.modelId(), modelId) || normalizedFolder == null) {
                    yield -1;
                }
                final String prefix = normalizeFolder(entry.folderPrefix());
                if (prefix == null) {
                    yield -1;
                }
                if (prefix.isEmpty()) {
                    yield 300;
                }
                if (normalizedFolder.equals(prefix) || normalizedFolder.startsWith(prefix + "/")) {
                    yield 300 + prefix.length();
                }
                yield -1;
            }
            case ROOT -> modelId != null && rootId != null
                    && Objects.equals(entry.modelId(), modelId)
                    && Objects.equals(entry.rootId(), rootId) ? 10_000 : -1;
        };
    }

    private static String normalizeFolder(String folder) {
        if (folder == null) {
            return null;
        }
        String clean = folder.strip().replace('\\', '/');
        while (clean.startsWith("/")) {
            clean = clean.substring(1);
        }
        while (clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        return clean;
    }

    private static AclEntry validateAndBuild(String repoId, AclGrantRequestDto request) {
        if (request == null) {
            throw new InvalidInputException("Permission request is required.");
        }
        final String subjectId = requiredText(request.getSubjectId(), "subjectId", 255);
        final AclScope scope = AclScope.valueOf(request.getScopeType().name());
        final String modelId = request.getModelId() == null || request.getModelId().isBlank() ? null : uuid(request.getModelId(), "modelId");
        final String folderPrefix = request.getFolderPrefix() == null || request.getFolderPrefix().isBlank()
                ? null
                : normalizeFolder(request.getFolderPrefix());
        final String rootId = request.getRootId() == null || request.getRootId().isBlank()
                ? null
                : requiredText(request.getRootId(), "rootId", 128);

        switch (scope) {
            case REPOSITORY -> {
                if (modelId != null || folderPrefix != null || rootId != null) {
                    throw new InvalidInputException("Repository-scoped permissions cannot specify modelId, folderPrefix, or rootId.");
                }
            }
            case MODEL -> {
                if (modelId == null || folderPrefix != null || rootId != null) {
                    throw new InvalidInputException("Model-scoped permissions require modelId only.");
                }
            }
            case FOLDER -> {
                if (modelId == null || folderPrefix == null || rootId != null) {
                    throw new InvalidInputException("Folder-scoped permissions require modelId and folderPrefix.");
                }
            }
            case ROOT -> {
                if (modelId == null || rootId == null || folderPrefix != null) {
                    throw new InvalidInputException("Root-scoped permissions require modelId and rootId.");
                }
            }
        }
        final var subjectType = org.mps.server.model.AclSubjectType.valueOf(request.getSubjectType().name());
        final String id = deterministicAclId(repoId, subjectType.name(), subjectId, scope.name(), modelId, folderPrefix, rootId);
        return new AclEntry(
                id,
                repoId,
                subjectType,
                subjectId,
                scope,
                modelId,
                folderPrefix,
                rootId,
                Permission.valueOf(request.getPermission().name()));
    }

    private static String deterministicAclId(String repoId, String subjectType, String subjectId,
            String scopeType, String modelId, String folderPrefix, String rootId) {
        final String key = String.join("\0",
                repoId,
                subjectType,
                subjectId,
                scopeType,
                modelId == null ? "" : modelId,
                folderPrefix == null ? "" : folderPrefix,
                rootId == null ? "" : rootId);
        return UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    private static AclEntryDto toDto(AclEntry entry) {
        return new AclEntryDto(
                entry.id(),
                entry.repoId(),
                AclSubjectTypeDto.valueOf(entry.subjectType().name()),
                entry.subjectId(),
                AclScopeTypeDto.valueOf(entry.scopeType().name()),
                PermissionLevelDto.valueOf(entry.permission().name()))
                .modelId(entry.modelId())
                .folderPrefix(entry.folderPrefix())
                .rootId(entry.rootId());
    }
}
