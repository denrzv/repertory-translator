package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.Authorized;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal;
import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.VerifiedGlossary;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves a DeepL request's glossary entry set to a content-verified glossary (design D4), each operation under
 * its own single-use permit: one lookup, the candidates' entries compared exactly, and a creation only when no
 * glossary has the derived name. It never trusts a name or an entry count, never picks among conflicting
 * candidates and never creates a glossary again after an ambiguous creation in this process. It is the only
 * creator of {@link VerifiedGlossary}. One resolver serves a process, so its memory of unresolved creations lasts
 * as long as the process.
 */
public final class GlossaryResolver {

    /**
     * The result: a verified glossary, or the reason it is not resolved with the gate refusal or the failed
     * operation, and the number of glossary operations sent, by operation.
     */
    public record Resolution(VerifiedGlossary glossary, String reason, GateRefusal refusal,
            ProviderOutcome.Failed failure, Map<Operation, Integer> sent) {

        public static final String REFUSED = "REFUSED";

        public Resolution {
            Map<Operation, Integer> copy = new EnumMap<>(Operation.class);
            copy.putAll(sent);
            sent = Collections.unmodifiableMap(copy);
        }

        public boolean verified() {
            return glossary != null;
        }
    }

    /** Which request of which plan, under which opt-in. */
    public record Request(long planId, String planDigest, String requestId, OptIn optIn) {

        public Request {
            Objects.requireNonNull(planDigest, "planDigest");
            Objects.requireNonNull(requestId, "requestId");
        }
    }

    private final DispatchGate gate;
    private final DispatchService service;
    private final DeepLGlossaries client;
    private final Clock clock;
    private final int maxCandidates;
    private final Set<String> unresolvedCreations = ConcurrentHashMap.newKeySet();

    public GlossaryResolver(DispatchGate gate, DispatchService service, DeepLGlossaries client, Clock clock,
            int maxCandidates) {
        this.gate = gate;
        this.service = service;
        this.client = client;
        this.clock = clock;
        this.maxCandidates = maxCandidates;
    }

    /** One resolution; its operations are counted whatever the result. */
    public Resolution resolve(Request request) {
        Map<Operation, Integer> sent = new EnumMap<>(Operation.class);
        DispatchGate.Decision lookup = authorize(request, Operation.GLOSSARY_LOOKUP, null);
        if (!lookup.issued()) {
            return refused(lookup.refusal(), sent);
        }
        GlossaryEntrySet set = lookup.authorized().prepared().request().glossarySet();
        GlossaryReply listed = send(lookup.authorized(), sent);
        if (!(listed instanceof GlossaryReply.Listed list)) {
            return failed(listed, sent);
        }
        List<GlossaryReply.Glossary> candidates = candidates(list, set);
        if (candidates.size() > maxCandidates) {
            return unresolved(OutcomeReason.GLOSSARY_CONFLICT, sent);
        }
        if (candidates.isEmpty()) {
            return create(request, set, sent);
        }
        return verify(request, set, candidates, sent);
    }

    private Resolution verify(Request request, GlossaryEntrySet set, List<GlossaryReply.Glossary> candidates,
            Map<Operation, Integer> sent) {
        List<String> equal = new ArrayList<>();
        for (GlossaryReply.Glossary candidate : candidates) {
            DispatchGate.Decision entries = authorize(request, Operation.GLOSSARY_ENTRIES, candidate.glossaryId());
            if (!entries.issued()) {
                return refused(entries.refusal(), sent);
            }
            GlossaryReply reply = send(entries.authorized(), sent);
            if (!(reply instanceof GlossaryReply.Entries retrieved)) {
                return failed(reply, sent);
            }
            if (set.sameContent(retrieved.pairs())) {
                equal.add(candidate.glossaryId());
            }
        }
        if (equal.size() != 1) {
            return unresolved(OutcomeReason.GLOSSARY_CONFLICT, sent);
        }
        return verified(equal.getFirst(), set, sent);
    }

    private Resolution create(Request request, GlossaryEntrySet set, Map<Operation, Integer> sent) {
        if (unresolvedCreations.contains(set.derivedName())) {
            return unresolved(OutcomeReason.GLOSSARY_CREATE_UNRESOLVED, sent);
        }
        DispatchGate.Decision creation = authorize(request, Operation.GLOSSARY_CREATE, null);
        if (!creation.issued()) {
            return refused(creation.refusal(), sent);
        }
        GlossaryReply reply = send(creation.authorized(), sent);
        if (reply instanceof GlossaryReply.Created created) {
            return matches(created.glossary(), set) ? verified(created.glossary().glossaryId(), set, sent)
                    : unresolved(OutcomeReason.GLOSSARY_MISMATCH, sent);
        }
        if (reply instanceof GlossaryReply.Failed f && f.failure().kind() == FailureKind.AMBIGUOUS) {
            unresolvedCreations.add(set.derivedName());
            ProviderOutcome.Failed uncertain = new ProviderOutcome.Failed(f.failure().meta(), FailureKind.AMBIGUOUS,
                    OutcomeReason.GLOSSARY_CREATE_UNCERTAIN, null, f.failure().usage());
            return new Resolution(null, uncertain.reason(), null, uncertain, sent);
        }
        return failed(reply, sent);
    }

    private static boolean matches(GlossaryReply.Glossary created, GlossaryEntrySet set) {
        return created.dictionaries().size() == 1 && pair(created.dictionaries().getFirst(), set)
                && created.dictionaries().getFirst().entryCount() == set.size();
    }

    private static boolean pair(GlossaryReply.Dictionary dictionary, GlossaryEntrySet set) {
        return set.sourceLanguage().equals(dictionary.sourceLanguage().toUpperCase(Locale.ROOT))
                && set.targetLanguage().equals(dictionary.targetLanguage().toUpperCase(Locale.ROOT));
    }

    private static List<GlossaryReply.Glossary> candidates(GlossaryReply.Listed list, GlossaryEntrySet set) {
        return list.glossaries().stream().filter(g -> set.derivedName().equals(g.name()))
                .filter(g -> g.dictionaries().size() == 1 && pair(g.dictionaries().getFirst(), set)).toList();
    }

    private DispatchGate.Decision authorize(Request request, Operation operation, String glossaryId) {
        return gate.authorize(new AuthorizationRequest(request.planId(), request.planDigest(), operation,
                request.requestId(), request.optIn(), null, null, null, glossaryId));
    }

    private GlossaryReply send(Authorized authorized, Map<Operation, Integer> sent) {
        DispatchService.Dispatched<GlossaryReply> dispatched = service.dispatch(authorized, client.contractVersion(),
                client::send);
        if (!dispatched.sent()) {
            return new GlossaryReply.Failed(dispatched.notSent());
        }
        GlossaryReply reply = dispatched.result();
        boolean transmitted = !(reply instanceof GlossaryReply.Failed f) || f.failure().kind() != FailureKind.NOT_SENT;
        if (transmitted) {
            sent.merge(authorized.permit().operation(), 1, Integer::sum);
        }
        return reply;
    }

    private Resolution verified(String glossaryId, GlossaryEntrySet set, Map<Operation, Integer> sent) {
        return new Resolution(new VerifiedGlossary(glossaryId, set.sourceLanguage(), set.targetLanguage(),
                set.contentDigest(), clock.instant()), null, null, null, sent);
    }

    private static Resolution refused(GateRefusal refusal, Map<Operation, Integer> sent) {
        return new Resolution(null, Resolution.REFUSED, refusal, null, sent);
    }

    private static Resolution unresolved(String reason, Map<Operation, Integer> sent) {
        return new Resolution(null, reason, null, null, sent);
    }

    private static Resolution failed(GlossaryReply reply, Map<Operation, Integer> sent) {
        if (reply instanceof GlossaryReply.Failed f) {
            return new Resolution(null, f.failure().reason(), null, f.failure(), sent);
        }
        return unresolved(OutcomeReason.MALFORMED_RESPONSE, sent);
    }
}
