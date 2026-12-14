package com.github.denrzv.repertorytranslator.domain.provider;

import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.FINGERPRINT;
import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.PLAN_DIGEST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Task 1.3: operations, permits, opt-ins, reservations, verified glossaries and refusals. */
class GateValuesTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    @Test
    void permitBindsEveryValue() {
        PreparedRequest prepared = ProviderFixtures.prepared(ProviderFixtures.request(ProviderName.DEEPL, "Sleep"),
                "{\"text\":[\"Sleep\"]}");
        DispatchPermit permit = permit(prepared);

        assertThat(permit.covers(prepared, FINGERPRINT)).isTrue();
        assertThat(permit.covers(prepared, "b".repeat(64))).isFalse();
        PreparedRequest otherBody = ProviderFixtures.prepared(prepared.request(), "{\"text\":[\"Waking\"]}");
        assertThat(permit.covers(otherBody, FINGERPRINT)).isFalse();
        PreparedRequest otherHost = new PreparedRequest(prepared.request(), Operation.TRANSLATE,
                Destination.https("api-free.deepl.com", "/v2/translate"), PreparedRequest.POST, prepared.body(),
                FINGERPRINT, 131_072);
        assertThat(permit.covers(otherHost, FINGERPRINT)).isFalse();
        PreparedRequest otherOperation = new PreparedRequest(prepared.request(), Operation.GLOSSARY_CREATE,
                prepared.destination(), PreparedRequest.POST, prepared.body(), FINGERPRINT, 131_072);
        assertThat(permit.covers(otherOperation, FINGERPRINT)).isFalse();
        assertThat(permit.expiredAt(NOW)).isFalse();
        assertThat(permit.expiredAt(NOW.plusSeconds(60))).isTrue();
        assertThat(permit).isEqualTo(permit(prepared)).hasSameHashCodeAs(permit(prepared));
    }

    @Test
    void optInCoversOnlyNamedOperations() {
        OptIn optIn = new OptIn(ProviderName.DEEPL, 4, PLAN_DIGEST,
                Set.of(Operation.TRANSLATE, Operation.GLOSSARY_LOOKUP, Operation.GLOSSARY_ENTRIES));
        assertThat(optIn.covers(ProviderName.DEEPL, 4, PLAN_DIGEST, Operation.TRANSLATE)).isTrue();
        assertThat(optIn.covers(ProviderName.DEEPL, 4, PLAN_DIGEST, Operation.GLOSSARY_CREATE)).isFalse();
        assertThat(optIn.covers(ProviderName.OPENAI, 4, PLAN_DIGEST, Operation.TRANSLATE)).isFalse();
        assertThat(optIn.covers(ProviderName.DEEPL, 5, PLAN_DIGEST, Operation.TRANSLATE)).isFalse();
        assertThat(optIn.covers(ProviderName.DEEPL, 4, "b".repeat(64), Operation.TRANSLATE)).isFalse();
        assertThat(optIn).isEqualTo(new OptIn(ProviderName.DEEPL, 4, PLAN_DIGEST,
                Set.of(Operation.GLOSSARY_ENTRIES, Operation.GLOSSARY_LOOKUP, Operation.TRANSLATE)));
    }

    @Test
    void reservationScopeAndAmount() {
        BudgetReservation.Scope scope = new BudgetReservation.Scope(4, PLAN_DIGEST, ProviderName.OPENAI,
                Operation.TRANSLATE);
        BudgetReservation reservation = new BudgetReservation("r1", scope, "USD", new BigDecimal("0.010000"));
        assertThat(reservation.scope()).isEqualTo(new BudgetReservation.Scope(4, PLAN_DIGEST, ProviderName.OPENAI,
                Operation.TRANSLATE));
        assertThat(reservation.scope()).isNotEqualTo(new BudgetReservation.Scope(4, PLAN_DIGEST, ProviderName.DEEPL,
                Operation.TRANSLATE));
        assertThatThrownBy(() -> new BudgetReservation("r", scope, "USD", new BigDecimal("-1")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void verifiedGlossaryMatchesItsSetOnly() {
        GlossaryEntrySet set = GlossaryEntrySet.of("en", "ru",
                List.of(ProviderFixtures.term("g1", "burning", "жгучая")));
        GlossaryEntrySet other = GlossaryEntrySet.of("en", "ru",
                List.of(ProviderFixtures.term("g1", "burning", "жжение")));
        VerifiedGlossary verified = new VerifiedGlossary("gid", "EN", "RU", set.contentDigest(), NOW);
        assertThat(verified.matches(set)).isTrue();
        assertThat(verified.matches(other)).isFalse();
        assertThat(verified.matches(null)).isFalse();
    }

    @Test
    void refusalListsEveryReasonInFixedOrder() {
        GateRefusal refusal = new GateRefusal(List.of(GateRefusal.Refusal.of(RefusalReason.NO_CREDENTIAL),
                GateRefusal.Refusal.of(RefusalReason.EXTERNAL_PROCESSING_NOT_PERMITTED),
                GateRefusal.Refusal.of(RefusalReason.NO_OPT_IN),
                GateRefusal.Refusal.of(RefusalReason.NO_CREDENTIAL)));
        assertThat(refusal.reasons()).containsExactly(RefusalReason.EXTERNAL_PROCESSING_NOT_PERMITTED,
                RefusalReason.NO_OPT_IN, RefusalReason.NO_CREDENTIAL);
        assertThatThrownBy(() -> new GateRefusal(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThat(new GateRefusal.Refusal(RefusalReason.PRICE_PROFILE_MISMATCH, "provider").toString())
                .isEqualTo("PRICE_PROFILE_MISMATCH (provider)");
    }

    @Test
    void destinationsCompareExactly() {
        Destination pro = Destination.https("api.deepl.com", "/v2/translate");
        assertThat(pro.uri().toString()).isEqualTo("https://api.deepl.com:443/v2/translate");
        assertThat(pro).isNotEqualTo(Destination.https("api-free.deepl.com", "/v2/translate"));
        assertThat(pro.withPath("/v3/glossaries/x/entries", "source_lang=EN&target_lang=RU").pathAndQuery())
                .isEqualTo("/v3/glossaries/x/entries?source_lang=EN&target_lang=RU");
        assertThat(ProviderName.parse("openai")).isEqualTo(ProviderName.OPENAI);
        assertThatThrownBy(() -> ProviderName.parse("other")).hasMessageContaining("unknown provider other");
    }

    static DispatchPermit permit(PreparedRequest prepared) {
        return new DispatchPermit("p1", 4, PLAN_DIGEST, "synthetic@1", prepared.operation(), prepared.provider(),
                prepared.destination(), FINGERPRINT, prepared.requestId(), prepared.payloadDigest(), "r1",
                new BigDecimal("0.000100"), "EUR", NOW.plusSeconds(60));
    }

    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
