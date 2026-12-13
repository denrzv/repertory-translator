package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Everything a provider would receive for an item under M3's provider-independent assumptions (rule
 * {@code tp-input-v1}): the unit, the transmitted glossary entries sorted by entry ID, and the transmitted hint
 * texts in order. It identifies inputs for estimation and deduplication only; it is not a request-cache key.
 */
public record EffectiveInput(String effectiveInputId, String unitId, List<Term> glossary, List<String> hints) {

    public static final String VERSION = "tp-input-v1";

    /** One transmitted glossary entry. */
    public record Term(String entryId, String sourceTerm, String targetTerm) {

        public Term {
            Objects.requireNonNull(entryId, "entryId");
            Objects.requireNonNull(sourceTerm, "sourceTerm");
            Objects.requireNonNull(targetTerm, "targetTerm");
        }

        public static Term of(GlossaryEntry entry) {
            return new Term(entry.entryId(), entry.sourceTerm(), entry.targetTerm());
        }
    }

    public EffectiveInput {
        Objects.requireNonNull(effectiveInputId, "effectiveInputId");
        Objects.requireNonNull(unitId, "unitId");
        glossary = List.copyOf(glossary);
        hints = List.copyOf(hints);
    }

    /** Creates an effective input and derives its ID; glossary terms are sorted by entry ID. */
    public static EffectiveInput of(String unitId, List<Term> glossary, List<String> hints) {
        List<Term> sorted = glossary.stream().sorted(Comparator.comparing(Term::entryId, CodePointOrder.TEXT))
                .toList();
        CanonicalEncoder encoder = CanonicalEncoder.sha256().list(4).text(VERSION).text(unitId).list(sorted.size());
        sorted.forEach(t -> encoder.textList(List.of(t.entryId(), t.sourceTerm(), t.targetTerm())));
        encoder.textList(hints);
        return new EffectiveInput(encoder.hexDigest(), unitId, sorted, hints);
    }

    public long glossaryCodePoints() {
        return glossary.stream().mapToLong(t -> Text.codePoints(t.sourceTerm()) + Text.codePoints(t.targetTerm()))
                .sum();
    }

    public long hintCodePoints() {
        return hints.stream().mapToLong(Text::codePoints).sum();
    }
}
