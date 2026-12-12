package com.github.denrzv.repertorytranslator.domain.source.graph;

import com.github.denrzv.repertorytranslator.domain.source.RemedyLinkRecord;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.util.ArrayList;
import java.util.List;

/**
 * Resolves remedy links through the completed native-ID index (design D3 step 5, D14). A link's eligibility
 * depends only on its own reasons.
 */
public final class LinkResolver {

    /** Lowest valid grade. */
    public static final long MIN_GRADE = 1;
    /** Highest valid grade. */
    public static final long MAX_GRADE = 4;

    private final NativeIdIndex index;

    public LinkResolver(NativeIdIndex index) {
        this.index = index;
    }

    public LinkResolution resolve(RemedyLinkRecord link) {
        List<RowKey> candidates = index.rowsOf(link.rubricNativeId());
        List<Anomaly> anomalies = new ArrayList<>(2);
        LinkResolution.Status status;
        RowKey resolved = null;
        if (candidates.size() == 1) {
            status = LinkResolution.Status.RESOLVED;
            resolved = candidates.getFirst();
        } else if (candidates.isEmpty()) {
            status = LinkResolution.Status.MISSING;
            anomalies.add(new Anomaly(AnomalyType.MISSING_REFERENCE, List.of(), link.rubricNativeId(),
                    link.sourcePosition(), "rubric native ID matches no row"));
        } else {
            status = LinkResolution.Status.AMBIGUOUS;
            anomalies.add(new Anomaly(AnomalyType.AMBIGUOUS_REFERENCE, candidates, link.rubricNativeId(),
                    link.sourcePosition(), "rubric native ID matches " + candidates.size() + " rows"));
        }
        Long grade = link.grade().longOrNull();
        if (grade == null || grade < MIN_GRADE || grade > MAX_GRADE) {
            anomalies.add(new Anomaly(AnomalyType.GRADE_OUT_OF_RANGE, resolved == null ? List.of() : List.of(resolved),
                    link.rubricNativeId(), link.sourcePosition(),
                    "grade " + link.grade() + " outside " + MIN_GRADE + "-" + MAX_GRADE));
        }
        Quarantine quarantine = Quarantine.of(anomalies.stream().map(a -> a.type().reason()).toList());
        return new LinkResolution(status, resolved, quarantine, anomalies);
    }
}
