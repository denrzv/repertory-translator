package com.github.denrzv.repertorytranslator.application.glossary;

import com.github.denrzv.repertorytranslator.application.WorkspaceMutation;
import com.github.denrzv.repertorytranslator.application.coverage.SnapshotSelection;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Approves, retires and lists glossary entries (design D6). Every approval or retirement creates the next
 * glossary version; entries are never edited or deleted. Approval records the owner's terminology decision only
 * and changes no memory evidence.
 */
public final class GlossaryService {

    private final WorkspaceMutation mutation;
    private final GlossaryStorage storage;

    public GlossaryService(WorkspaceMutation mutation, GlossaryStorage storage) {
        this.mutation = mutation;
        this.storage = storage;
    }

    /** {@code repertory glossary approve}. */
    public record ApproveRequest(String sourceLanguage, String targetLanguage, String sourceTerm, String targetTerm,
            String dataset, String chapterContext, String note, Path workspace) {
    }

    public GlossaryEntry approve(ApproveRequest request) {
        GlossaryStore.NewEntry entry = newEntry(request);
        return mutation.run(WorkspaceMutation.Target.existing(request.workspace()), storage::openGlossaryForWrite,
                GlossaryStore::recoverAbandonedWork, (store, lock) -> {
                    int current = store.currentVersion();
                    checkApproval(store.entries(current), current, entry);
                    return store.approve(entry);
                });
    }

    /** {@code repertory glossary retire}; returns the new glossary version. */
    public int retire(String entryId, String reason, Path workspace) {
        checkRetireRequest(entryId, reason);
        return mutation.run(WorkspaceMutation.Target.existing(workspace), storage::openGlossaryForWrite,
                GlossaryStore::recoverAbandonedWork, (store, lock) -> {
                    int current = store.currentVersion();
                    checkRetirement(store.entries(current), current, entryId);
                    return store.retire(entryId, reason);
                });
    }

    /**
     * Validates an approval request without reading the workspace. Shared with the glossary preview, so both
     * refuse with the same diagnostic.
     */
    public static GlossaryStore.NewEntry newEntry(ApproveRequest request) {
        require(request.sourceLanguage(), "--source-language");
        require(request.targetLanguage(), "--target-language");
        require(request.sourceTerm(), "--source-term");
        require(request.targetTerm(), "--target-term");
        if (request.chapterContext() != null) {
            require(request.chapterContext(), "--chapter-context");
        }
        String dataset = request.dataset() == null ? null : SnapshotSelection.dataset(request.dataset()).value();
        return new GlossaryStore.NewEntry(request.sourceLanguage(), request.targetLanguage(), request.sourceTerm(),
                request.targetTerm(), dataset, request.chapterContext(), request.note());
    }

    /** Refuses an approval when an active entry has the same key at {@code version}. Side-effect free. */
    public static void checkApproval(List<GlossaryEntry> entries, int version, GlossaryStore.NewEntry entry) {
        entries.stream().filter(e -> e.activeAt(version) && sameKey(e, entry)).findFirst().ifPresent(e -> {
            throw new InvalidRequest("an active entry exists for this term (" + e.entryId() + "); retire it first");
        });
    }

    /** Validates a retirement request without reading the workspace. */
    public static void checkRetireRequest(String entryId, String reason) {
        require(entryId, "--entry");
        require(reason, "--reason");
    }

    /** Returns the entry to retire, or refuses an unknown or retired entry. Side-effect free. */
    public static GlossaryEntry checkRetirement(List<GlossaryEntry> entries, int version, String entryId) {
        GlossaryEntry entry = entries.stream().filter(e -> e.entryId().equals(entryId)).findFirst()
                .orElseThrow(() -> new InvalidRequest("unknown glossary entry " + entryId));
        if (!entry.activeAt(version)) {
            throw new InvalidRequest("glossary entry " + entryId + " is already retired");
        }
        return entry;
    }

    /** {@code repertory glossary list}: the version read and the entries active at it. */
    public record Listing(int version, List<GlossaryEntry> active) {
    }

    public Listing list(Integer version, Path workspace) {
        try (GlossaryQueries queries = storage.openGlossaryForRead(workspace)) {
            int current = queries.currentVersion();
            int read = version == null ? current : version;
            if (read < 0 || read > current) {
                throw new InvalidRequest("unknown glossary version " + read + "; the current version is " + current);
            }
            return new Listing(read, queries.entries(read).stream().filter(e -> e.activeAt(read)).toList());
        }
    }

    private static boolean sameKey(GlossaryEntry existing, GlossaryStore.NewEntry entry) {
        return existing.sourceLanguage().equals(entry.sourceLanguage())
                && existing.targetLanguage().equals(entry.targetLanguage())
                && GlossaryEntry.termKey(existing.sourceTerm()).equals(GlossaryEntry.termKey(entry.sourceTerm()))
                && Objects.equals(existing.dataset(), entry.dataset())
                && Objects.equals(GlossaryEntry.contextKey(existing.chapterContext()),
                        GlossaryEntry.contextKey(entry.chapterContext()));
    }

    private static void require(String value, String option) {
        if (Text.isBlank(value)) {
            throw new InvalidRequest("give a non-blank " + option);
        }
    }
}
