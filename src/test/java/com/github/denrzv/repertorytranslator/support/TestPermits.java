package com.github.denrzv.repertorytranslator.support;

import com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchPermit;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import java.time.Instant;
import java.util.UUID;

/**
 * Test-only permits for adapter tests that exercise the adapter's own binding checks without the gate. Production
 * code creates permits only in the gate and consumes them only in the registry (architecture rule 7).
 */
public final class TestPermits {

    public static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    private TestPermits() {
    }

    /** A consumed permit that binds exactly {@code prepared}. */
    public static ConsumedPermit consumed(PreparedRequest prepared) {
        return new ConsumedPermit(permit(prepared, prepared.payloadDigest()), NOW);
    }

    /** A consumed permit for {@code prepared} with another payload digest. */
    public static ConsumedPermit forOtherPayload(PreparedRequest prepared) {
        return new ConsumedPermit(permit(prepared, "0".repeat(64)), NOW);
    }

    public static DispatchPermit permit(PreparedRequest prepared, String payloadDigest) {
        return new DispatchPermit(UUID.randomUUID().toString(), 4, "d".repeat(64), "plan@1", prepared.operation(),
                prepared.provider(), prepared.destination(), prepared.settingsFingerprint(), prepared.requestId(),
                payloadDigest, null, null, null, NOW.plusSeconds(60));
    }
}
