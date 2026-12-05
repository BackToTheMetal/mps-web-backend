package org.mps.server.rest.controller;

import java.util.List;

import org.mps.server.rest.api.PermissionsApi;
import org.mps.server.rest.dto.AclEntryDto;
import org.mps.server.rest.dto.AclGrantRequestDto;
import org.mps.server.service.AuthorizationService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AccessControlController implements PermissionsApi {
    private final AuthorizationService authorization;

    public AccessControlController(AuthorizationService authorization) {
        this.authorization = authorization;
    }

    @Override
    public ResponseEntity<List<AclEntryDto>> listPermissions(String repo) {
        return ResponseEntity.ok(authorization.listPermissions(repo));
    }

    @Override
    public ResponseEntity<AclEntryDto> upsertPermission(String repo, AclGrantRequestDto aclGrantRequestDto) {
        return ResponseEntity.ok(authorization.upsertPermission(repo, aclGrantRequestDto));
    }

    @Override
    public ResponseEntity<Void> deletePermission(String repo, String aclId) {
        authorization.deletePermission(repo, aclId);
        return ResponseEntity.noContent().build();
    }
}
