package com.github.denrzv.repertorytranslator.application.memory;

/** A memory revision. Only {@code PUBLISHED} revisions are ever read by lookups and reports. */
public record Revision(long id, RevisionKind kind, boolean published, String createdAt) {
}
