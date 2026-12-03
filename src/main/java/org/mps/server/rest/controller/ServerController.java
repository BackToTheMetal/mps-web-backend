package org.mps.server.rest.controller;

import java.util.List;

import org.mps.server.rest.api.ServerApi;
import org.mps.server.rest.dto.ExperimentsDto;
import org.mps.server.rest.dto.HealthResponseDto;
import org.mps.server.rest.dto.LanguageReleaseDto;
import org.mps.server.service.ServerInfoService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@RestController
public class ServerController implements ServerApi {
    private final ServerInfoService serverInfo;

    public ServerController(ServerInfoService serverInfo) {
        this.serverInfo = serverInfo;
    }

    @Override
    public ResponseEntity<HealthResponseDto> health() {
        return ResponseEntity.ok(serverInfo.health());
    }

    @Override
    public ResponseEntity<ExperimentsDto> experiments() {
        final int port = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest().getLocalPort() : 8080;
        return ResponseEntity.ok(serverInfo.experiments(port));
    }

    @Override
    public ResponseEntity<List<LanguageReleaseDto>> languages() {
        return ResponseEntity.ok(serverInfo.languages());
    }
}
