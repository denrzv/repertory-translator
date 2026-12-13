package com.github.denrzv.repertorytranslator.domain.memory;

import java.util.Set;

/** An evidence rule version: how a supplied label is assessed for automatic flags. */
public interface EvidenceRule {

    /** The rule version, such as {@code tm-evidence-v1}. */
    String version();

    /** Returns the automatic flags of a supplied label, sorted by name. */
    Set<EvidenceFlag> assess(String sourceText, String targetText, boolean quarantined);
}
