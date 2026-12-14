package com.github.denrzv.repertorytranslator.adapter.out.deepl;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.application.provider.AuthorizationRequest;
import com.github.denrzv.repertorytranslator.application.provider.Contexts;
import com.github.denrzv.repertorytranslator.application.provider.DispatchGate;
import com.github.denrzv.repertorytranslator.application.provider.DispatchService;
import com.github.denrzv.repertorytranslator.application.provider.PermitRegistry;
import com.github.denrzv.repertorytranslator.application.provider.PlanDispatchContext;
import com.github.denrzv.repertorytranslator.application.provider.ProviderBinding;
import com.github.denrzv.repertorytranslator.application.provider.RequestBuilder;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.PriceUnit;
import com.github.denrzv.repertorytranslator.domain.provider.Authorized;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.support.InMemoryReservationLedger;
import com.github.denrzv.repertorytranslator.support.LoopbackDestinations;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Tasks 3.3 and 7.1: single-use permits through the gate, the dispatch service and the DeepL adapter. */
class DeepLReplayTest {

    private static final String RESERVATION = "res-1";
    private static final EstimateProfile.Role ROLE = new EstimateProfile.Role("deepl", "quality_optimized",
            new EstimateProfile.Price(PriceUnit.CHARACTER, "EUR", LocalDate.of(2026, 12, 1), new BigDecimal("20"),
                    null, null), null, null);

    private final DeepLStubs stubs = new DeepLStubs(new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized",
            50, 131_072, true, 3, 1, 1, 2, 1_048_576));
    private final PlanDispatchContext context = Contexts.plan().role(ROLE).item(List.of("Sleep"), "early").build();
    private final PermitRegistry registry = new PermitRegistry(DeepLStubs.CLOCK);
    private final DispatchGate gate;
    private final DispatchService service;

    DeepLReplayTest() {
        InMemoryReservationLedger ledger = new InMemoryReservationLedger().reserve(new BudgetReservation(RESERVATION,
                new BudgetReservation.Scope(4, Contexts.DIGEST, ProviderName.DEEPL, Operation.TRANSLATE), "EUR",
                BigDecimal.ONE));
        gate = new DispatchGate(id -> Optional.of(context), new ProviderBinding(stubs.provider,
                stubs.provider.glossaries()), new RecordingCredentials(), ledger, registry, DeepLStubs.CLOCK,
                DispatchSettings.DEFAULT);
        service = new DispatchService(gate, registry, DeepLStubs.CLOCK);
    }

    @AfterEach
    void stop() {
        stubs.close();
    }

    private Authorized authorize() {
        ProviderRequest request = new RequestBuilder(stubs.provider).build(context).requests().getFirst();
        DispatchGate.Decision decision = gate.authorize(AuthorizationRequest.translate(4, Contexts.DIGEST,
                request.requestId(), new OptIn(ProviderName.DEEPL, 4, Contexts.DIGEST,
                        EnumSet.of(Operation.TRANSLATE)), RESERVATION));
        assertThat(decision.issued()).as(String.valueOf(decision.refusal())).isTrue();
        return decision.authorized();
    }

    private static ProviderOutcome.Failed failed(ProviderOutcome outcome) {
        assertThat(outcome).isInstanceOf(ProviderOutcome.Failed.class);
        return (ProviderOutcome.Failed) outcome;
    }

    @Test
    void replayAfterAnAmbiguousOutcome() {
        stubs.server.stubFor(post(urlEqualTo(DeepLStubs.TRANSLATE)).willReturn(okJson("{\"translations\":[]}")
                .withFixedDelay(3_000)));
        Authorized authorized = authorize();

        ProviderOutcome.Failed first = failed(service.translate(authorized, stubs.provider));
        ProviderOutcome.Failed second = failed(service.translate(authorized, stubs.provider));

        assertThat(first.kind()).isEqualTo(FailureKind.AMBIGUOUS);
        assertThat(second.kind()).isEqualTo(FailureKind.NOT_SENT);
        assertThat(second.reason()).isEqualTo(OutcomeReason.PERMIT_ALREADY_USED);
        stubs.server.verify(1, anyRequestedFor(anyUrl()));
    }

    @Test
    void sequentialReplayAfterARejection() {
        stubs.server.stubFor(post(urlEqualTo(DeepLStubs.TRANSLATE)).willReturn(
                com.github.tomakehurst.wiremock.client.WireMock.aResponse().withStatus(400)));
        Authorized authorized = authorize();

        assertThat(failed(service.translate(authorized, stubs.provider)).kind()).isEqualTo(FailureKind.REJECTED);
        assertThat(failed(service.translate(authorized, stubs.provider)).reason())
                .isEqualTo(OutcomeReason.PERMIT_ALREADY_USED);
        stubs.server.verify(1, anyRequestedFor(anyUrl()));
    }

    @Test
    void concurrentReplay() throws Exception {
        stubs.server.stubFor(post(urlEqualTo(DeepLStubs.TRANSLATE)).willReturn(okJson(
                "{\"translations\":[{\"text\":\"рано\",\"billed_characters\":5}]}")));
        Authorized authorized = authorize();
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<ProviderOutcome>> calls = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            calls.add(() -> {
                start.await();
                return service.translate(authorized, stubs.provider);
            });
        }
        List<ProviderOutcome> outcomes = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            List<Future<ProviderOutcome>> futures = calls.stream().map(pool::submit).toList();
            start.countDown();
            for (Future<ProviderOutcome> future : futures) {
                outcomes.add(future.get());
            }
        }

        stubs.server.verify(1, anyRequestedFor(anyUrl()));
        assertThat(outcomes).filteredOn(o -> o instanceof ProviderOutcome.Translated).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o instanceof ProviderOutcome.Failed).hasSize(15)
                .allSatisfy(o -> assertThat(((ProviderOutcome.Failed) o).reason())
                        .isEqualTo(OutcomeReason.PERMIT_ALREADY_USED));
    }

    private com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit consume(Authorized authorized) {
        com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit consumed = registry.consume(
                authorized.permit()).consumed();
        assertThat(consumed).isNotNull();
        return consumed;
    }

    @Test
    void consumedPermitReplayedDirectlyAgainstTheAdapter() {
        stubs.server.stubFor(post(urlEqualTo(DeepLStubs.TRANSLATE)).willReturn(okJson(
                "{\"translations\":[{\"text\":\"рано\",\"billed_characters\":5}]}")));
        Authorized authorized = authorize();
        var consumed = consume(authorized);

        ProviderOutcome first = stubs.provider.send(authorized.prepared(), consumed);
        ProviderOutcome.Failed second = failed(stubs.provider.send(authorized.prepared(), consumed));

        assertThat(first).isInstanceOf(ProviderOutcome.Translated.class);
        assertThat(second.kind()).isEqualTo(FailureKind.NOT_SENT);
        assertThat(second.reason()).isEqualTo(OutcomeReason.PERMIT_ALREADY_USED);
        stubs.server.verify(1, anyRequestedFor(anyUrl()));
    }

    @Test
    void consumedPermitReplayedDirectlyAfterAnAmbiguousOutcome() {
        stubs.server.stubFor(post(urlEqualTo(DeepLStubs.TRANSLATE)).willReturn(okJson("{\"translations\":[]}")
                .withFixedDelay(3_000)));
        Authorized authorized = authorize();
        var consumed = consume(authorized);

        ProviderOutcome.Failed first = failed(stubs.provider.send(authorized.prepared(), consumed));
        ProviderOutcome.Failed second = failed(stubs.provider.send(authorized.prepared(), consumed));

        assertThat(first.kind()).isEqualTo(FailureKind.AMBIGUOUS);
        assertThat(second.kind()).isEqualTo(FailureKind.NOT_SENT);
        assertThat(second.reason()).isEqualTo(OutcomeReason.PERMIT_ALREADY_USED);
        stubs.server.verify(1, anyRequestedFor(anyUrl()));
    }

    @Test
    void consumedPermitReplayedConcurrentlyAgainstTheAdapter() throws Exception {
        stubs.server.stubFor(post(urlEqualTo(DeepLStubs.TRANSLATE)).willReturn(okJson(
                "{\"translations\":[{\"text\":\"рано\",\"billed_characters\":5}]}")));
        Authorized authorized = authorize();
        var consumed = consume(authorized);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ProviderOutcome>> futures = new ArrayList<>();
        List<ProviderOutcome> outcomes = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < 16; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return stubs.provider.send(authorized.prepared(), consumed);
                }));
            }
            start.countDown();
            for (Future<ProviderOutcome> future : futures) {
                outcomes.add(future.get());
            }
        }

        stubs.server.verify(1, anyRequestedFor(anyUrl()));
        assertThat(outcomes).filteredOn(o -> o instanceof ProviderOutcome.Translated).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o instanceof ProviderOutcome.Failed).hasSize(15)
                .allSatisfy(o -> assertThat(((ProviderOutcome.Failed) o).reason())
                        .isEqualTo(OutcomeReason.PERMIT_ALREADY_USED));
    }

    @Test
    void lookupPermitUsedForCreation() {
        PlanDispatchContext glossaryPlan = Contexts.plan().role(ROLE).item(List.of("Sleep"), "early", List.of(),
                List.of(com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.term("g1", "early",
                        "рано"))).build();
        DispatchGate glossaryGate = new DispatchGate(id -> Optional.of(glossaryPlan), new ProviderBinding(
                stubs.provider, stubs.provider.glossaries()), new RecordingCredentials(),
                new InMemoryReservationLedger(), registry, DeepLStubs.CLOCK, DispatchSettings.DEFAULT);
        ProviderRequest request = new RequestBuilder(stubs.provider).build(glossaryPlan).requests().getFirst();
        DispatchGate.Decision lookup = glossaryGate.authorize(new AuthorizationRequest(4, Contexts.DIGEST,
                Operation.GLOSSARY_LOOKUP, request.requestId(), new OptIn(ProviderName.DEEPL, 4, Contexts.DIGEST,
                        EnumSet.of(Operation.GLOSSARY_LOOKUP)), null, null, null, null));
        assertThat(lookup.issued()).isTrue();
        com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest create = stubs.provider.glossaries()
                .prepareCreate(request);
        com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit consumed = registry.consume(
                lookup.authorized().permit()).consumed();

        var reply = stubs.provider.glossaries().send(create, consumed);

        assertThat(reply).isInstanceOf(com.github.denrzv.repertorytranslator.application.provider.GlossaryReply
                .Failed.class);
        ProviderOutcome.Failed failed = ((com.github.denrzv.repertorytranslator.application.provider.GlossaryReply
                .Failed) reply).failure();
        assertThat(failed.kind()).isEqualTo(FailureKind.NOT_SENT);
        assertThat(failed.reason()).isEqualTo(OutcomeReason.PERMIT_BINDING_MISMATCH);
        stubs.server.verify(0, anyRequestedFor(anyUrl()));
        assertThat(stubs.policy).isInstanceOf(LoopbackDestinations.class);
    }
}
