package com.github.denrzv.repertorytranslator.application.provider;

import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.deepl;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.provider.Authorized;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchPermit;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Task 3.3: single-use permits, expiry and send-time revalidation. */
class DispatchServiceTest {

    private static final List<String> SLEEP = List.of("Sleep");
    private static final String TEN = "abcdefghij";

    private final AtomicInteger sends = new AtomicInteger();
    private final FakeProvider provider = new FakeProvider(deepl(), (prepared, permit) -> {
        sends.incrementAndGet();
        assertThat(permit).isNotNull();
        assertThat(permit.permit().covers(prepared, prepared.settingsFingerprint())).isTrue();
        return new ProviderOutcome.Translated(ProviderOutcome.Meta.of(prepared, "fake-v1"), Map.of(
                prepared.request().items().getFirst().effectiveInputId(), "перевод"), null, List.of());
    });
    private final Gates gates = new Gates(provider).context(Contexts.plan().role(Gates.deeplRole()).item(SLEEP, TEN))
            .reserve("1.000000", "EUR");

    private Authorized authorized() {
        DispatchGate.Decision decision = gates.authorize(gates.translate(gates.request(0)));
        assertThat(decision.issued()).isTrue();
        return decision.authorized();
    }

    private static String reason(ProviderOutcome outcome) {
        assertThat(outcome).isInstanceOf(ProviderOutcome.Failed.class);
        ProviderOutcome.Failed failed = (ProviderOutcome.Failed) outcome;
        assertThat(failed.kind()).isEqualTo(FailureKind.NOT_SENT);
        return failed.reason();
    }

    @Test
    void permitIsUsedAndTheProviderCalledOnce() {
        assertThat(gates.service.translate(authorized(), provider)).isInstanceOf(ProviderOutcome.Translated.class);
        assertThat(sends).hasValue(1);
    }

    @Test
    void noPermit() {
        Authorized genuine = authorized();
        DispatchPermit p = genuine.permit();
        DispatchPermit forged = new DispatchPermit("not-issued", p.planId(), p.planDigest(), p.snapshotRef(),
                p.operation(), p.provider(), p.destination(), p.settingsFingerprint(), p.requestId(),
                p.payloadDigest(), p.reservationId(), p.reservedAmount(), p.currency(), p.expiresAt());
        DispatchPermit altered = new DispatchPermit(p.permitId(), p.planId(), p.planDigest(), p.snapshotRef(),
                p.operation(), p.provider(), p.destination(), p.settingsFingerprint(), p.requestId(),
                "0".repeat(64), p.reservationId(), p.reservedAmount(), p.currency(), p.expiresAt());

        assertThat(reason(gates.service.translate(new Authorized(genuine.prepared(), forged, genuine.optIn()),
                provider))).isEqualTo(OutcomeReason.NO_PERMIT);
        assertThat(reason(gates.service.translate(new Authorized(genuine.prepared(), altered, genuine.optIn()),
                provider))).isEqualTo(OutcomeReason.NO_PERMIT);
        assertThat(sends).hasValue(0);
    }

    @Test
    void sequentialReplay() {
        Authorized authorized = authorized();
        gates.service.translate(authorized, provider);

        assertThat(reason(gates.service.translate(authorized, provider))).isEqualTo(OutcomeReason.PERMIT_ALREADY_USED);
        assertThat(sends).hasValue(1);
    }

    @Test
    void concurrentReplay() throws Exception {
        Authorized authorized = authorized();
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<ProviderOutcome>> calls = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            calls.add(() -> {
                start.await();
                return gates.service.translate(authorized, provider);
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

        assertThat(sends).hasValue(1);
        assertThat(outcomes).filteredOn(o -> o instanceof ProviderOutcome.Translated).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o instanceof ProviderOutcome.Failed).hasSize(15)
                .allSatisfy(o -> assertThat(reason(o)).isEqualTo(OutcomeReason.PERMIT_ALREADY_USED));
    }

    @Test
    void expiredPermit() {
        Authorized authorized = authorized();
        gates.clock.advance(Duration.ofSeconds(61));

        assertThat(reason(gates.service.translate(authorized, provider))).isEqualTo(OutcomeReason.PERMIT_EXPIRED);
        assertThat(reason(gates.service.translate(authorized, provider)))
                .as("an expired permit stays consumed").isEqualTo(OutcomeReason.PERMIT_ALREADY_USED);
        assertThat(sends).hasValue(0);
    }

    @Test
    void rightsWithdrawnBetweenAuthorizationAndSend() {
        Authorized authorized = authorized();
        gates.context(Contexts.plan().right(RightsDecision.DENIED).role(Gates.deeplRole()).item(SLEEP, TEN));

        DispatchService.Dispatched<ProviderOutcome> dispatched = gates.service.dispatch(authorized, "fake-v1",
                provider::send);

        assertThat(dispatched.sent()).isFalse();
        assertThat(dispatched.notSent().reason()).isEqualTo(OutcomeReason.AUTHORIZATION_STALE);
        assertThat(dispatched.stale()).extracting(Refusal::reason)
                .containsExactly(RefusalReason.EXTERNAL_PROCESSING_NOT_PERMITTED);
        assertThat(sends).hasValue(0);
        assertThat(reason(gates.service.translate(authorized, provider))).isEqualTo(OutcomeReason.PERMIT_ALREADY_USED);
    }
}
