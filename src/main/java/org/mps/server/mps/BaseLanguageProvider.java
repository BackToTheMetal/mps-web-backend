package org.mps.server.mps;

import java.util.Set;

import org.springframework.stereotype.Component;

/** Makes the BaseLanguage bundled with the pinned MPS runtime available to web models. */
@Component
public final class BaseLanguageProvider implements LanguageProvider {
    @Override
    public String id() {
        return "baseLanguage";
    }

    @Override
    public Set<String> languages() {
        return Set.of("jetbrains.mps.baseLanguage");
    }
}
