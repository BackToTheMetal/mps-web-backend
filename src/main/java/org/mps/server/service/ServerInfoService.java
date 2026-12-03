package org.mps.server.service;

import java.util.List;

import org.mps.server.rest.dto.ExperimentsDto;
import org.mps.server.rest.dto.HealthResponseDto;
import org.mps.server.rest.dto.LanguageReleaseDto;

public interface ServerInfoService {
    HealthResponseDto health();

    ExperimentsDto experiments(int localPort);

    List<LanguageReleaseDto> languages();
}
