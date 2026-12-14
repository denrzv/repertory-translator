package com.github.denrzv.repertorytranslator.application.provider;

import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.deepl;
import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.openai;
import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.term;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchPermit;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** Task 3.1: the dispatch gate's eight conditions, each alone and together. */
class DispatchGateTest {

    private static final String TEN = "abcdefghij";
    private static final List<String> SLEEP = List.of("Sleep");
    private static final String EUR = "EUR";

    private static Gates deeplGates() {
        return new Gates(deepl()).context(Contexts.plan().role(Gates.deeplRole()).item(SLEEP, TEN));
    }

    private static List<RefusalReason> reasons(DispatchGate.Decision decision) {
        assertThat(decision.issued()).as("refused").isFalse();
        return decision.refusal().reasons();
    }

    @Test
    void permittedRequestIsAuthorizedAndBound() {
        Gates gates = deeplGates().reserve("0.010000", EUR);
        ProviderRequest request = gates.request(0);

        DispatchGate.Decision decision = gates.authorize(gates.translate(request));

        assertThat(decision.issued()).isTrue();
        DispatchPermit permit = decision.authorized().permit();
        PreparedRequest prepared = decision.authorized().prepared();
        assertThat(permit.planId()).isEqualTo(4);
        assertThat(permit.planDigest()).isEqualTo(Contexts.DIGEST);
        assertThat(permit.snapshotRef()).isEqualTo("plan@1");
        assertThat(permit.operation()).isEqualTo(Operation.TRANSLATE);
        assertThat(permit.provider()).isEqualTo(ProviderName.DEEPL);
        assertThat(permit.destination()).isEqualTo(prepared.destination());
        assertThat(permit.settingsFingerprint()).isEqualTo(gates.provider.settingsFingerprint());
        assertThat(permit.requestId()).isEqualTo(request.requestId());
        assertThat(permit.payloadDigest()).isEqualTo(gates.provider.prepare(request, null).payloadDigest());
        assertThat(permit.reservationId()).isEqualTo(Gates.RESERVATION);
        assertThat(permit.reservedAmount()).isEqualByComparingTo("0.004");
        assertThat(permit.currency()).isEqualTo(EUR);
        assertThat(permit.expiresAt()).isEqualTo(Gates.START.plusSeconds(60));
        assertThat(permit.covers(prepared, gates.provider.settingsFingerprint())).isTrue();
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.006");
    }

    @Test
    void unknownPlan() {
        Gates gates = deeplGates();
        ProviderRequest request = gates.request(0);
        AuthorizationRequest other = new AuthorizationRequest(99, Contexts.DIGEST, Operation.TRANSLATE,
                request.requestId(), gates.optIn(), Gates.RESERVATION, null, null, null);

        assertThat(reasons(gates.authorize(other))).containsExactly(RefusalReason.UNKNOWN_PLAN);
    }

    @Test
    void stalePlanDigest() {
        Gates gates = deeplGates().reserve("0.010000", EUR);
        ProviderRequest request = gates.request(0);
        AuthorizationRequest stale = new AuthorizationRequest(4, "e".repeat(64), Operation.TRANSLATE,
                request.requestId(), gates.optIn(), Gates.RESERVATION, null, null, null);

        assertThat(reasons(gates.authorize(stale))).contains(RefusalReason.PLAN_DIGEST_MISMATCH);
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.010000");
    }

    @Test
    void requestIdFromAnotherPlan() {
        Gates gates = deeplGates().reserve("0.010000", EUR);
        ProviderRequest fromPlan5 = new RequestBuilder(gates.provider).build(Contexts.plan().id(5, "5".repeat(64))
                .item(SLEEP, TEN).build()).requests().getFirst();

        assertThat(reasons(gates.authorize(gates.translate(fromPlan5)))).containsExactly(RefusalReason.UNKNOWN_REQUEST);
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.010000");
    }

    @Test
    void arbitraryPayloadUnderAValidPlan() {
        Gates gates = deeplGates().reserve("0.010000", EUR);
        ProviderRequest request = gates.request(0);
        PreparedRequest genuine = gates.provider.prepare(request, null);
        PreparedRequest edited = new PreparedRequest(request, Operation.TRANSLATE, genuine.destination(),
                genuine.method(), "{k1=not in plan 4}".getBytes(StandardCharsets.UTF_8),
                genuine.settingsFingerprint(), genuine.maxBodyBytes());
        AuthorizationRequest forged = new AuthorizationRequest(4, Contexts.DIGEST, Operation.TRANSLATE,
                request.requestId(), gates.optIn(), Gates.RESERVATION, edited, null, null);

        assertThat(reasons(gates.authorize(forged))).containsExactly(RefusalReason.PAYLOAD_PROVENANCE_MISMATCH);
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.010000");

        AuthorizationRequest same = new AuthorizationRequest(4, Contexts.DIGEST, Operation.TRANSLATE,
                request.requestId(), gates.optIn(), Gates.RESERVATION, genuine, null, null);
        assertThat(gates.authorize(same).issued()).as("an equal caller-prepared payload is accepted").isTrue();
    }

    @Test
    void finalBodyOverTheLimit() {
        Gates gates = new Gates(new FakeProvider(deepl()).padded(200_000))
                .context(Contexts.plan().role(Gates.deeplRole()).item(SLEEP, TEN)).reserve("0.010000", EUR);

        assertThat(reasons(gates.authorize(gates.translate(gates.request(0)))))
                .containsExactly(RefusalReason.REQUEST_TOO_LARGE);
    }

    @Test
    void memoryOnlyPlan() {
        Gates gates = new Gates(deepl()).context(Contexts.plan().memoryOnly().role(Gates.deeplRole())
                .item(SLEEP, TEN)).reserve("0.010000", EUR);

        assertThat(reasons(gates.authorize(gates.translate(gates.request(0))))).containsExactly(
                RefusalReason.MEMORY_ONLY);
    }

    @Test
    void snapshotWithUnknownRights() {
        Gates gates = new Gates(deepl()).context(Contexts.plan().right(RightsDecision.UNKNOWN)
                .role(Gates.deeplRole()).item(SLEEP, TEN)).reserve("0.010000", EUR);

        assertThat(reasons(gates.authorize(gates.translate(gates.request(0))))).containsExactly(
                RefusalReason.EXTERNAL_PROCESSING_NOT_PERMITTED);
    }

    @Test
    void evidenceRejectedAfterPlanning() {
        Gates gates = new Gates(openai("example-model")).context(Contexts.plan()
                .role(Gates.tokenRole("openai", "example-model", "1.00", "4.00"))
                .add(SLEEP, TEN, List.of("подсказка"), List.of(), "ELIGIBLE", List.of(),
                        List.of(new Refusal(RefusalReason.HINT_EVIDENCE_NOT_ACTIVE, "position 1 hint 1"))));
        gates.ledger.reserve(new com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation(
                Gates.RESERVATION, new com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation.Scope(
                        4, Contexts.DIGEST, ProviderName.OPENAI, Operation.TRANSLATE), "USD", BigDecimal.ONE));

        assertThat(reasons(gates.authorize(gates.translate(gates.request(0)))))
                .containsExactly(RefusalReason.HINT_EVIDENCE_NOT_ACTIVE);
    }

    @Test
    void deeplIgnoresHintEvidenceItDoesNotTransmit() {
        Gates gates = new Gates(deepl()).context(Contexts.plan().role(Gates.deeplRole())
                .add(SLEEP, TEN, List.of("подсказка"), List.of(), "ELIGIBLE", List.of(),
                        List.of(new Refusal(RefusalReason.HINT_EVIDENCE_NOT_ACTIVE, "position 1 hint 1"))))
                .reserve("0.010000", EUR);

        assertThat(gates.authorize(gates.translate(gates.request(0))).issued()).isTrue();
    }

    @Test
    void glossaryEntryRetiredAfterPlanning() {
        List<EffectiveInput.Term> terms = List.of(term("g1", "burning", "жгучая"));
        Gates gates = new Gates(openai("example-model")).context(Contexts.plan()
                .role(Gates.tokenRole("openai", "example-model", "1.00", "4.00"))
                .add(SLEEP, TEN, List.of(), terms, "ELIGIBLE",
                        List.of(new Refusal(RefusalReason.GLOSSARY_ENTRY_NOT_APPROVED, "g1")), List.of()));

        assertThat(reasons(gates.authorize(gates.translate(gates.request(0)))))
                .contains(RefusalReason.GLOSSARY_ENTRY_NOT_APPROVED);
    }

    @Test
    void optInForAnotherProvider() {
        Gates gates = deeplGates().reserve("0.010000", EUR);
        ProviderRequest request = gates.request(0);
        var openAiOptIn = new com.github.denrzv.repertorytranslator.domain.provider.OptIn(ProviderName.OPENAI, 4,
                Contexts.DIGEST, Gates.READ_AND_TRANSLATE);

        assertThat(reasons(gates.authorize(AuthorizationRequest.translate(4, Contexts.DIGEST, request.requestId(),
                openAiOptIn, Gates.RESERVATION)))).containsExactly(RefusalReason.NO_OPT_IN);
        assertThat(reasons(gates.authorize(AuthorizationRequest.translate(4, Contexts.DIGEST, request.requestId(),
                null, Gates.RESERVATION)))).containsExactly(RefusalReason.NO_OPT_IN);
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.010000");
    }

    @Test
    void creationNotOptedIn() {
        Gates gates = glossaryGates();
        ProviderRequest request = gates.request(0);

        assertThat(reasons(gates.authorize(gates.operation(Operation.GLOSSARY_CREATE, request, gates.optIn()))))
                .containsExactly(RefusalReason.NO_OPT_IN);
        assertThat(gates.authorize(gates.operation(Operation.GLOSSARY_CREATE, request,
                gates.optIn(EnumSet.of(Operation.GLOSSARY_CREATE)))).issued()).isTrue();
    }

    @Test
    void missingKey() {
        Gates gates = deeplGates().reserve("0.010000", EUR);
        gates.credential = false;

        DispatchGate.Decision decision = gates.authorize(gates.translate(gates.request(0)));

        assertThat(reasons(decision)).containsExactly(RefusalReason.NO_CREDENTIAL);
        assertThat(decision.refusal().refusals()).allMatch(r -> r.detail() == null);
        assertThat(decision.refusal().toString()).doesNotContain("synthetic-test-value");
    }

    @Test
    void characterPriceForOpenAi() {
        Gates gates = new Gates(openai("example-model")).context(Contexts.plan()
                .role(Gates.characterRole("example-mt", "example-model", "20.00", EUR)).item(SLEEP, TEN));

        DispatchGate.Decision decision = gates.authorize(gates.translate(gates.request(0)));

        assertThat(reasons(decision)).contains(RefusalReason.PRICE_PROFILE_MISMATCH)
                .doesNotContain(RefusalReason.COST_UNKNOWN);
        assertThat(decision.refusal().refusals()).filteredOn(r -> r.reason() == RefusalReason.PRICE_PROFILE_MISMATCH)
                .extracting(Refusal::detail).anyMatch(d -> d.startsWith("provider:")).anyMatch(d -> d.startsWith(
                        "unit:"));
    }

    @Test
    void priceForAnotherModel() {
        Gates gates = new Gates(openai("example-model-b")).context(Contexts.plan()
                .role(Gates.tokenRole("openai", "example-model-a", "1.00", "4.00")).item(SLEEP, TEN));

        DispatchGate.Decision decision = gates.authorize(gates.translate(gates.request(0)));

        assertThat(decision.refusal().refusals()).filteredOn(r -> r.reason() == RefusalReason.PRICE_PROFILE_MISMATCH)
                .extracting(Refusal::detail).containsExactly("model: pinned example-model-a, used example-model-b");
    }

    @Test
    void noPrice() {
        Gates gates = new Gates(deepl()).context(Contexts.plan().item(SLEEP, TEN)).reserve("0.010000", EUR);

        assertThat(reasons(gates.authorize(gates.translate(gates.request(0))))).containsExactly(
                RefusalReason.COST_UNKNOWN);
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.010000");
    }

    @Test
    void reservationTooSmall() {
        Gates gates = deeplGates().reserve("0.003000", EUR);

        assertThat(reasons(gates.authorize(gates.translate(gates.request(0))))).containsExactly(
                RefusalReason.RESERVATION_EXHAUSTED);
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.003000");
    }

    @Test
    void noReservationAndCurrencyMismatch() {
        Gates gates = deeplGates();
        assertThat(reasons(gates.authorize(gates.translate(gates.request(0))))).containsExactly(
                RefusalReason.NO_RESERVATION);
        gates.reserve("0.010000", "USD");
        assertThat(reasons(gates.authorize(gates.translate(gates.request(0))))).containsExactly(
                RefusalReason.CURRENCY_MISMATCH);
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.010000");
    }

    @Test
    void reservationForAnotherProvider() {
        Gates gates = deeplGates().reserve(ProviderName.OPENAI, "0.010000", EUR);

        assertThat(reasons(gates.authorize(gates.translate(gates.request(0))))).containsExactly(
                RefusalReason.RESERVATION_SCOPE_MISMATCH);
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.010000");
    }

    @Test
    void twoRequestsShareAReservation() {
        Gates gates = new Gates(deepl()).context(Contexts.plan().role(Gates.deeplRole()).item(SLEEP, TEN)
                .item(List.of("Head"), TEN)).reserve("0.010000", EUR);

        assertThat(gates.authorize(gates.translate(gates.request(0))).issued()).isTrue();
        assertThat(gates.authorize(gates.translate(gates.request(1))).issued()).isTrue();
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.002000");
    }

    @Test
    void concurrentConsumption() throws Exception {
        Contexts contexts = Contexts.plan().role(Gates.deeplRole());
        for (int i = 0; i < 8; i++) {
            contexts.item(List.of("Chapter " + i), TEN);
        }
        Gates gates = new Gates(deepl()).context(contexts).reserve("0.010000", EUR);
        List<ProviderRequest> requests = gates.build().requests();
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<DispatchGate.Decision>> calls = new ArrayList<>();
        for (ProviderRequest request : requests) {
            calls.add(() -> {
                start.await();
                return gates.authorize(gates.translate(request));
            });
        }
        List<DispatchGate.Decision> decisions = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<DispatchGate.Decision>> futures = calls.stream().map(pool::submit).toList();
            start.countDown();
            for (Future<DispatchGate.Decision> future : futures) {
                decisions.add(future.get());
            }
        }

        assertThat(decisions).filteredOn(DispatchGate.Decision::issued).hasSize(2);
        assertThat(decisions).filteredOn(d -> !d.issued())
                .allSatisfy(d -> assertThat(d.refusal().reasons()).containsExactly(RefusalReason.RESERVATION_EXHAUSTED))
                .hasSize(6);
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.002000");
    }

    @Test
    void lookupWithoutReservation() {
        Gates gates = glossaryGates();
        ProviderRequest request = gates.request(0);

        DispatchGate.Decision lookup = gates.authorize(gates.operation(Operation.GLOSSARY_LOOKUP, request,
                gates.optIn()));
        DispatchGate.Decision entries = gates.authorize(gates.operation(Operation.GLOSSARY_ENTRIES, request,
                gates.optIn()));

        assertThat(lookup.issued()).isTrue();
        assertThat(lookup.authorized().permit().reservationId()).isNull();
        assertThat(lookup.authorized().permit().operation()).isEqualTo(Operation.GLOSSARY_LOOKUP);
        assertThat(entries.authorized().permit().destination().path()).isEqualTo("/v3/glossaries/glossary-1/entries");
    }

    @Test
    void translationWithAGlossaryNeedsAVerifiedGlossary() {
        Gates gates = glossaryGates().reserve("1.000000", EUR);

        assertThat(reasons(gates.authorize(gates.translate(gates.request(0))))).containsExactly(
                RefusalReason.GLOSSARY_NOT_VERIFIED);
    }

    @Test
    void severalConditionsFail() {
        Gates gates = new Gates(deepl()).context(Contexts.plan().right(RightsDecision.UNKNOWN)
                .role(Gates.deeplRole()).item(SLEEP, TEN)).reserve("0.010000", EUR);
        gates.credential = false;
        ProviderRequest request = gates.request(0);

        DispatchGate.Decision decision = gates.authorize(AuthorizationRequest.translate(4, Contexts.DIGEST,
                request.requestId(), null, Gates.RESERVATION));

        assertThat(reasons(decision)).containsExactly(RefusalReason.EXTERNAL_PROCESSING_NOT_PERMITTED,
                RefusalReason.NO_OPT_IN, RefusalReason.NO_CREDENTIAL);
        assertThat(gates.ledger.unused(Gates.RESERVATION)).isEqualByComparingTo("0.010000");
    }

    private static Gates glossaryGates() {
        return new Gates(deepl()).context(Contexts.plan().role(Gates.deeplRole())
                .item(SLEEP, TEN, List.of(), List.of(term("g1", "burning", "жгучая"))));
    }
}
