package com.github.denrzv.repertorytranslator.domain.provider;

import java.time.Instant;
import java.util.Objects;

/**
 * A DeepL glossary whose retrieved entries were compared exactly with a request's entry set. Only the glossary
 * resolver creates it. It is valid only within the time-to-live of the translation permit that uses it.
 */
public record VerifiedGlossary(String glossaryId, String sourceLanguage, String targetLanguage,
        String contentDigest, Instant verifiedAt) {

    public VerifiedGlossary {
        Objects.requireNonNull(glossaryId, "glossaryId");
        Objects.requireNonNull(sourceLanguage, "sourceLanguage");
        Objects.requireNonNull(targetLanguage, "targetLanguage");
        Objects.requireNonNull(contentDigest, "contentDigest");
        Objects.requireNonNull(verifiedAt, "verifiedAt");
    }

    /** Whether it verified exactly this entry set. */
    public boolean matches(GlossaryEntrySet set) {
        return set != null && contentDigest.equals(set.contentDigest()) && sourceLanguage.equals(set.sourceLanguage())
                && targetLanguage.equals(set.targetLanguage());
    }
}
