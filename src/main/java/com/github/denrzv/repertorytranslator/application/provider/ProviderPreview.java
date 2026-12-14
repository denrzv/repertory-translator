package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.util.List;

/**
 * A provider preview (design D10): how a stored plan's provider items would be split into requests, with the
 * recorded right, the eligible request count under D9 conditions 2–3, capability gaps, required glossaries as
 * {@code UNRESOLVED}, reservation estimates or the price-role mismatch, and the items not built. The payload text
 * is present only when asked for.
 */
public record ProviderPreview(long planId, String planDigest, ProviderName provider, String contractVersion,
        String settingsFingerprint, RightsDecision externalProcessing, List<Refusal> planProblems,
        int eligibleRequests, List<Request> requests, List<NotBuilt> notBuilt) {

    public static final String UNRESOLVED = "UNRESOLVED";

    public ProviderPreview {
        planProblems = List.copyOf(planProblems);
        requests = List.copyOf(requests);
        notBuilt = List.copyOf(notBuilt);
    }

    /** One request: items covered, texts sent, body bytes, eligibility, gaps, glossary and cost. */
    public record Request(String requestId, int items, int texts, long bytes, boolean eligible,
            List<Refusal> refusals, List<Gap> gaps, Glossary glossary, ReservationEstimate estimate,
            List<Refusal> costRefusals, String payload) {

        public Request {
            refusals = List.copyOf(refusals);
            gaps = List.copyOf(gaps);
            costRefusals = List.copyOf(costRefusals);
        }
    }

    /** A capability gap of one item: hints not sent, or glossary entries not applied with their causes. */
    public record Gap(String key, String gap, int count, List<String> causes) {

        public Gap {
            causes = List.copyOf(causes);
        }
    }

    /** A glossary a run would need; never resolved by a preview. */
    public record Glossary(int entries, String contentDigest, String derivedName, String status) {
    }

    /** Plan items not built into any request, with the reason. */
    public record NotBuilt(List<Integer> positions, String reason, long size, long limit) {

        public NotBuilt {
            positions = List.copyOf(positions);
        }
    }

    public int itemsNotSent() {
        return notBuilt.stream().mapToInt(n -> n.positions().size()).sum();
    }
}
