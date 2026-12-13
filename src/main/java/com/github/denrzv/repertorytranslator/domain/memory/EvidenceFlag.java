package com.github.denrzv.repertorytranslator.domain.memory;

/** Automatic evidence flags. They are declared in name order, so an {@code EnumSet} iterates sorted by name. */
public enum EvidenceFlag {
    CORRUPTED_TEXT,
    IDENTICAL_TO_SOURCE,
    MIXED_SCRIPT_WORD,
    NO_CYRILLIC,
    QUARANTINED_SOURCE
}
