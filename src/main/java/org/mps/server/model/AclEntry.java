package org.mps.server.model;

/**
 * Access control rule scoped to a repository, model, folder prefix, or root node.
 */
public record AclEntry(
        String id,
        String repoId,
        AclSubjectType subjectType,
        String subjectId,
        AclScope scopeType,
        String modelId,
        String folderPrefix,
        String rootId,
        Permission permission) {
}
