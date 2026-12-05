package org.mps.server.rest.controller;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mps.server.config.SecurityConfiguration;
import org.mps.server.model.AccessDeniedException;
import org.mps.server.rest.advice.GlobalExceptionHandler;
import org.mps.server.rest.dto.AclEntryDto;
import org.mps.server.rest.dto.AclScopeTypeDto;
import org.mps.server.rest.dto.AclSubjectTypeDto;
import org.mps.server.rest.dto.HealthResponseDto;
import org.mps.server.rest.dto.PermissionLevelDto;
import org.mps.server.service.AuthorizationService;
import org.mps.server.service.RepositoryService;
import org.mps.server.service.ServerInfoService;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = {ServerController.class, AccessControlController.class})
@Import({SecurityConfiguration.class, GlobalExceptionHandler.class})
@TestPropertySource(properties = "mps.server.security.enabled=true")
class SecurityWebTest {
    private static final String REPO_ID = UUID.randomUUID().toString();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ServerInfoService serverInfoService;

    @MockitoBean
    private RepositoryService repositoryService;

    @MockitoBean
    private AuthorizationService authorizationService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void healthIsPublicWhileApiEndpointsRequireJwt() throws Exception {
        Mockito.when(serverInfoService.health()).thenReturn(new HealthResponseDto("ready", "2026.1.2"));
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ready"));

        mockMvc.perform(get("/api/repositories/{repo}/permissions", REPO_ID))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Authentication is required."));
    }

    @Test
    void returnsForbiddenWhenServiceDeniesAndOkWhenAuthorized() throws Exception {
        Mockito.when(authorizationService.listPermissions(REPO_ID))
                .thenThrow(new AccessDeniedException("ADMIN permission is required for repository " + REPO_ID + "."));

        mockMvc.perform(get("/api/repositories/{repo}/permissions", REPO_ID)
                        .with(jwt().jwt(j -> j.subject("viewer"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").exists());

        final var entry = new AclEntryDto(
                UUID.randomUUID().toString(), REPO_ID, AclSubjectTypeDto.USER, "alice", AclScopeTypeDto.FOLDER, PermissionLevelDto.WRITE)
                .modelId(UUID.randomUUID().toString())
                .folderPrefix("Team/Alice");
        Mockito.when(authorizationService.upsertPermission(Mockito.eq(REPO_ID), Mockito.any())).thenReturn(entry);

        mockMvc.perform(put("/api/repositories/{repo}/permissions", REPO_ID)
                        .with(jwt().jwt(j -> j.subject("admin")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subjectType\":\"USER\",\"subjectId\":\"alice\",\"scopeType\":\"FOLDER\",\"modelId\":\""
                                + entry.getModelId() + "\",\"folderPrefix\":\"Team/Alice\",\"permission\":\"WRITE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.permission").value("WRITE"));
    }

    @Test
    void allowsUrlEncodedSlashInBranchName() throws Exception {
        mockMvc.perform(get(URI.create("/api/repositories/" + REPO_ID + "/branches/work%2Ftest/working-copy"))
                        .with(jwt().jwt(j -> j.subject("admin"))))
                .andExpect(status().isNotFound());
    }
}
