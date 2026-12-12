package com.github.denrzv.repertorytranslator.domain.source;

/**
 * Russian values supplied by the source, kept verbatim and separate from the source text. They are imported
 * evidence with provenance, never a claim of human review. Each part may be null.
 */
public record SuppliedLocalization(String label, String comment, String sourceTag) {

    /** The target language of supplied values in M1. */
    public static final String TARGET_LANGUAGE = "ru";

    /** No supplied values. */
    public static final SuppliedLocalization NONE = new SuppliedLocalization(null, null, null);
}
