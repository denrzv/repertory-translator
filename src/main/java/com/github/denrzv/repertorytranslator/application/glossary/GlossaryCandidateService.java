package com.github.denrzv.repertorytranslator.application.glossary;

import com.github.denrzv.repertorytranslator.application.coverage.SnapshotSelection;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.importing.SnapshotInfo;
import com.github.denrzv.repertorytranslator.application.memory.BuildMemoryService;
import com.github.denrzv.repertorytranslator.application.memory.MemoryQueries;
import com.github.denrzv.repertorytranslator.application.memory.MemoryStorage;
import com.github.denrzv.repertorytranslator.application.memory.StoredEvidence;
import com.github.denrzv.repertorytranslator.application.memory.WorkingScope;
import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.glossary.CandidateExtractor;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.domain.glossary.StopWords;
import com.github.denrzv.repertorytranslator.domain.glossary.TermCount;
import com.github.denrzv.repertorytranslator.domain.glossary.TermTokenizer;
import com.github.denrzv.repertorytranslator.domain.memory.KeyKind;
import com.github.denrzv.repertorytranslator.domain.memory.MatchResolver;
import com.github.denrzv.repertorytranslator.domain.memory.MatchText;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reports glossary candidates (design D6). Read-only: candidates are never stored. Observed forms come only from
 * usable evidence whose whole normalized source text equals the term, ignoring case; terms are never aligned
 * inside longer labels.
 */
public final class GlossaryCandidateService {

    private final MemoryStorage memory;
    private final GlossaryStorage glossary;

    public GlossaryCandidateService(MemoryStorage memory, GlossaryStorage glossary) {
        this.memory = memory;
        this.glossary = glossary;
    }

    public CandidateReport candidates(CandidateRequest request) {
        if (request.maxWords() < 1 || request.maxWords() > 3) {
            throw new InvalidRequest("--max-words must be 1, 2 or 3");
        }
        if (request.minFrequency() < 1 || request.limit() < 1) {
            throw new InvalidRequest("--min-frequency and --limit must be at least 1");
        }
        DatasetId dataset = SnapshotSelection.dataset(request.datasetId());
        try (MemoryQueries queries = memory.openForMemoryRead(request.workspace());
                GlossaryQueries entries = glossary.openGlossaryForRead(request.workspace())) {
            SnapshotInfo snapshot = SnapshotSelection.select(dataset, request.snapshot(),
                    queries.publishedSnapshots(dataset));
            String language = snapshot.source().sourceLanguage();
            CandidateExtractor extractor = new CandidateExtractor(StopWords.of(language), request.maxWords());
            queries.forEachSourceRow(snapshot.ref(), row -> {
                if (!row.quarantined() && WorkingScope.includes(row.scope(), request.allScopes())) {
                    extractor.add(row.sourceText(), Text.isBlank(row.suppliedLabel()));
                }
            });
            List<TermCount> terms = extractor.candidates(request.minFrequency(), request.limit());
            long revision = queries.latestPublishedRevision();
            Observed observed = observe(queries, revision, dataset, language, terms);
            int version = entries.currentVersion();
            Set<String> approved = approvedTerms(entries.entries(version), version, language, dataset);
            List<CandidateReport.Candidate> candidates = terms.stream().map(t -> new CandidateReport.Candidate(
                    t.term(), t.words(), t.frequency(), t.gapFrequency(), observed.forms(t.term()),
                    observed.containing().getOrDefault(t.term(), 0L), approved.contains(t.term()))).toList();
            return new CandidateReport(snapshot, CandidateExtractor.VERSION, revision, version,
                    StopWords.listName(language), WorkingScope.name(request.allScopes()), candidates);
        }
    }

    private static Set<String> approvedTerms(List<GlossaryEntry> entries, int version, String language,
            DatasetId dataset) {
        Set<String> approved = new HashSet<>();
        entries.stream().filter(e -> e.activeAt(version) && e.sourceLanguage().equals(language)
                && e.targetLanguage().equals(BuildMemoryService.TARGET_LANGUAGE)
                && (e.dataset() == null || e.dataset().equals(dataset.value())))
                .forEach(e -> approved.add(TermTokenizer.key(e.sourceTerm())));
        return approved;
    }

    /** One pass over usable evidence: whole-label forms and containing counts for the reported terms. */
    private static Observed observe(MemoryQueries queries, long revision, DatasetId dataset, String language,
            List<TermCount> terms) {
        Set<String> wanted = new HashSet<>();
        terms.forEach(t -> wanted.add(t.term()));
        Map<String, List<StoredEvidence>> whole = new HashMap<>();
        Map<String, Long> containing = new HashMap<>();
        queries.forEachEvidence(revision, stored -> {
            if (!usable(stored, dataset, language)) {
                return;
            }
            List<String> words = TermTokenizer.words(stored.evidence().content().sourceText());
            String label = MatchText.normalize(stored.evidence().content().sourceText())
                    .toLowerCase(java.util.Locale.ROOT);
            if (wanted.contains(label)) {
                whole.computeIfAbsent(label, k -> new ArrayList<>()).add(stored);
            }
            for (String term : wanted) {
                if (CandidateExtractor.contains(words, term)) {
                    containing.merge(term, 1L, Long::sum);
                }
            }
        });
        return new Observed(whole, containing);
    }

    private static boolean usable(StoredEvidence stored, DatasetId dataset, String language) {
        return stored.status().usable() && stored.evidence().reuseScope().permits(dataset)
                && stored.evidence().content().sourceLanguage().equals(language)
                && stored.evidence().content().targetLanguage().equals(BuildMemoryService.TARGET_LANGUAGE);
    }

    /** Whole-label evidence and containing counts by term. */
    private record Observed(Map<String, List<StoredEvidence>> whole, Map<String, Long> containing) {

        List<CandidateReport.Form> forms(String term) {
            Map<String, List<StoredEvidence>> byForm = new LinkedHashMap<>();
            whole.getOrDefault(term, List.of()).stream()
                    .sorted(java.util.Comparator.comparing(StoredEvidence::id))
                    .forEach(e -> byForm.computeIfAbsent(MatchText.normalize(e.evidence().content().targetText()),
                            k -> new ArrayList<>()).add(e));
            List<CandidateReport.Form> forms = new ArrayList<>();
            byForm.forEach((normalized, evidence) -> {
                Map<UpstreamClass, Set<String>> units = new EnumMap<>(UpstreamClass.class);
                Set<String> all = new HashSet<>();
                for (StoredEvidence e : evidence) {
                    String unit = e.keys().get(KeyKind.EXACT_PATH).orElse(e.id());
                    all.add(unit);
                    units.computeIfAbsent(e.evidence().upstreamClass(), k -> new HashSet<>()).add(unit);
                }
                Map<UpstreamClass, Integer> byClass = new TreeMap<>();
                units.forEach((k, v) -> byClass.put(k, v.size()));
                forms.add(new CandidateReport.Form(evidence.getFirst().evidence().content().targetText(), all.size(),
                        byClass));
            });
            forms.sort(java.util.Comparator.comparingInt(CandidateReport.Form::support).reversed()
                    .thenComparing(f -> MatchText.normalize(f.text()), MatchResolver::compareCodePoints));
            return forms;
        }
    }
}
