package org.mps.server.model;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

public record LanguageVersion(
        int version,
        Map<String, String> dependencies) {
    public LanguageVersion {
        dependencies = dependencies == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(dependencies));
    }
}
