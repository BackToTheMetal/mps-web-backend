package org.mps.server.model;

/**
 * Resource granularity for {@link AclEntry} rules, ordered from broadest to most specific.
 */
public enum AclScope {
    REPOSITORY,
    MODEL,
    FOLDER,
    ROOT
}
