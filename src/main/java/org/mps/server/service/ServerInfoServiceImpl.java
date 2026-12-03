package org.mps.server.service;

import com.fasterxml.jackson.core.type.TypeReference;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.mps.server.config.ServerProperties;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.JsonCodec;
import org.mps.server.mps.MpsRuntime;
import org.mps.server.rest.dto.ExperimentDto;
import org.mps.server.rest.dto.ExperimentsDto;
import org.mps.server.rest.dto.HealthResponseDto;
import org.mps.server.rest.dto.LanguageReleaseDto;
import org.springframework.stereotype.Service;

@Service
public final class ServerInfoServiceImpl implements ServerInfoService {
    private static final String BACKEND = "dolt";

    private record ProfileEntry(
            String id,
            String name,
            String backend,
            String editorUrl,
            String inspectorUrl) {
    }

    private final ServerProperties settings;
    private final MpsRuntime runtime;
    private final List<ProfileEntry> profiles;
    private final ProfileEntry current;

    public ServerInfoServiceImpl(ServerProperties settings, MpsRuntime runtime) throws IOException {
        this.settings = settings;
        this.runtime = runtime;
        if (settings.experimentFile() == null || settings.experimentFile().isBlank()) {
            this.current = new ProfileEntry(BACKEND, "Dolt Blocks", BACKEND, "", null);
            this.profiles = List.of(current);
        } else {
            try (final var json = Files.newBufferedReader(Path.of(settings.experimentFile()))) {
                final List<ProfileEntry> all = JsonCodec.MAPPER.readValue(json, new TypeReference<>() {
                });
                this.profiles = all.stream().filter(item -> BACKEND.equals(item.backend())).toList();
            }
            this.current = this.profiles.stream().filter(item -> settings.experimentId() == null || settings.experimentId().isBlank() || settings.experimentId().equals(item.id()))
                    .findFirst().orElseThrow(() -> new InvalidInputException("No configured Dolt profile matches the requested experiment."));
        }
    }

    @Override
    public HealthResponseDto health() {
        return new HealthResponseDto("ready", MpsRuntime.VERSION);
    }

    @Override
    public ExperimentsDto experiments(int localPort) {
        final String origin = settings.editorOrigin() == null || settings.editorOrigin().isBlank() ? "http://127.0.0.1:" + localPort : settings.editorOrigin();
        final var active = new ExperimentDto(current.id(), current.name(), current.backend(), origin).inspectorUrl(current.inspectorUrl());
        final var list = profiles.stream().map(p -> p.id().equals(current.id()) ? active
                        : new ExperimentDto(p.id(), p.name(), p.backend(), p.editorUrl()).inspectorUrl(p.inspectorUrl())).toList();
        return new ExperimentsDto(active, list);
    }

    @Override
    public List<LanguageReleaseDto> languages() {
        return runtime.releases();
    }
}
