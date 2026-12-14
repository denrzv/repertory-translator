package com.github.denrzv.repertorytranslator.application.provider;

import java.util.Objects;

/** The provider adapter a gate is bound to and, for DeepL, its glossary operations (else null). */
public record ProviderBinding(TranslationProvider translation, DeepLGlossaries glossaries) {

    public ProviderBinding {
        Objects.requireNonNull(translation, "translation");
    }
}
