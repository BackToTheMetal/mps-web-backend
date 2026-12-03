package org.mps.server.model;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public record ModelInfo(
        String id,
        String reference,
        String module,
        String name,
        List<String> imports,
        Map<String, LanguageVersion> languages) {

    public ModelInfo {
        imports = imports == null ? List.of() : imports.stream().distinct().sorted().toList();
        languages = languages == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(languages));
    }

    public ModelInfo withLanguage(String provider, LanguageVersion version) {
        final var updated = new TreeMap<>(languages);
        updated.put(provider, version);
        return new ModelInfo(id, reference, module, name, imports, updated);
    }

    public ModelInfo withImports(List<String> nextImports) {
        return new ModelInfo(id, reference, module, name, nextImports, languages);
    }
}
