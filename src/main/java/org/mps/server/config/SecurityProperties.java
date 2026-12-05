package org.mps.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Security settings controlling stateless OIDC/JWT authentication and hierarchical ACL enforcement.
 */
@ConfigurationProperties("mps.server.security")
public record SecurityProperties(
        boolean enabled,
        String issuerUri,
        String jwkSetUri,
        String groupsClaim,
        String adminGroup) {
    public SecurityProperties {
        groupsClaim = groupsClaim == null || groupsClaim.isBlank() ? "groups" : groupsClaim.strip();
        adminGroup = adminGroup == null || adminGroup.isBlank() ? "mps-admins" : adminGroup.strip();
    }
}
