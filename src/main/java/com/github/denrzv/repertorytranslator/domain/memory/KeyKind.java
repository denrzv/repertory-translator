package com.github.denrzv.repertorytranslator.domain.memory;

/** Context tiers from most to least specific; the declaration order is the tier order. */
public enum KeyKind {
    EXACT_PATH,
    CHAPTER_PARENT,
    PARENT,
    TEXT
}
