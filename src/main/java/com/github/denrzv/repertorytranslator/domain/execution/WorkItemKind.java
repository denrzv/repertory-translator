package com.github.denrzv.repertorytranslator.domain.execution;

/** What a work item does (run-execution "Work items from the execution context"). */
public enum WorkItemKind {
    /** One provider request, covering every plan item it groups. */
    DISPATCH,
    /** One local application of a reusable memory form. */
    APPLY,
    /** A provider item the request builder could not send (rights or size). */
    BLOCKED,
    /** A provider item that alone exceeds the provider's size limit. */
    OVERSIZED,
    /** A memory-only plan item that is never filled. */
    UNMATCHED
}
