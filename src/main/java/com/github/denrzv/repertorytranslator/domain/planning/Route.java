package com.github.denrzv.repertorytranslator.domain.planning;

/** How a scheduled item would be filled. */
public enum Route {
    /** Applied locally from a {@code REUSABLE} memory decision. */
    MEMORY,
    /** Sent to a translation provider. */
    PROVIDER,
    /** Not filled: a memory-only plan has no provider. */
    UNMATCHED
}
