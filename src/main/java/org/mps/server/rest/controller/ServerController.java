package org.mps.server.rest.controller;

import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

import org.mps.server.rest.api.ServerApi;
import org.mps.server.rest.dto.ExperimentsDto;
import org.mps.server.rest.dto.HealthResponseDto;
import org.mps.server.rest.dto.LanguageReleaseDto;
import org.mps.server.service.ServerInfoService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
public final class ServerController implements ServerApi {
    private final ServerInfoService serverInfo;
    private final HttpServletRequest request;

    public ServerController(ServerInfoService serverInfo, HttpServletRequest request) {
        this.serverInfo = serverInfo;
        this.request = request;
    }

    @Override
    public ResponseEntity<HealthResponseDto> health() {
        return ResponseEntity.ok(serverInfo.health());
    }

    @Override
    public ResponseEntity<ExperimentsDto> experiments() {
        return ResponseEntity.ok(serverInfo.experiments(request.getLocalPort()));
    }

    @Override
    public ResponseEntity<List<LanguageReleaseDto>> languages() {
        return ResponseEntity.ok(serverInfo.languages());
    }
}
