package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.Authorized;
import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import java.time.Clock;
import java.util.List;

/**
 * Sends an authorized request at most once (design D9): consume the permit, reject an expired one, revalidate
 * conditions 2–5 against the current workspace, then hand the request and the consumed permit to the adapter. A
 * consumed permit stays consumed whatever follows.
 */
public final class DispatchService {

    /** Sends one prepared request under a consumed permit; the adapter's own send. */
    @FunctionalInterface
    public interface Sender<T> {

        T send(PreparedRequest prepared, ConsumedPermit permit);
    }

    /**
     * The result of a dispatch: what the sender returned, or why nothing was sent. {@code stale} lists the failing
     * conditions of an {@code AUTHORIZATION_STALE} refusal.
     */
    public record Dispatched<T>(T result, ProviderOutcome.Failed notSent, List<Refusal> stale) {

        public Dispatched {
            stale = List.copyOf(stale);
        }

        public boolean sent() {
            return notSent == null;
        }
    }

    private final DispatchGate gate;
    private final PermitRegistry registry;
    private final Clock clock;

    public DispatchService(DispatchGate gate, PermitRegistry registry, Clock clock) {
        this.gate = gate;
        this.registry = registry;
        this.clock = clock;
    }

    /** Dispatches a translation and returns the provider outcome or the {@code NOT_SENT} refusal. */
    public ProviderOutcome translate(Authorized authorized, TranslationProvider provider) {
        Dispatched<ProviderOutcome> dispatched = dispatch(authorized, provider.contract().contractVersion(),
                provider::send);
        return dispatched.sent() ? dispatched.result() : dispatched.notSent();
    }

    public <T> Dispatched<T> dispatch(Authorized authorized, String contractVersion, Sender<T> sender) {
        java.util.Objects.requireNonNull(authorized, "authorized");
        PermitRegistry.Consumption consumption = registry.consume(authorized.permit());
        if (consumption.consumed() == null) {
            return notSent(authorized, contractVersion, consumption.refusal(), List.of());
        }
        if (authorized.permit().expiredAt(clock.instant())) {
            return notSent(authorized, contractVersion, OutcomeReason.PERMIT_EXPIRED, List.of());
        }
        List<Refusal> stale = gate.revalidate(authorized);
        if (!stale.isEmpty()) {
            return notSent(authorized, contractVersion, OutcomeReason.AUTHORIZATION_STALE, stale);
        }
        return new Dispatched<>(sender.send(authorized.prepared(), consumption.consumed()), null, List.of());
    }

    private static <T> Dispatched<T> notSent(Authorized authorized, String contractVersion, String reason,
            List<Refusal> stale) {
        ProviderOutcome.Meta meta = ProviderOutcome.Meta.of(authorized.prepared(), contractVersion);
        return new Dispatched<>(null, ProviderOutcome.Failed.notSent(meta, reason), stale);
    }
}
