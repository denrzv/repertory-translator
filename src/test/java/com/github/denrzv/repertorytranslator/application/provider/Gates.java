package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.PriceUnit;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.Credential;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettings;
import com.github.denrzv.repertorytranslator.support.InMemoryReservationLedger;
import com.github.denrzv.repertorytranslator.support.MutableClock;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/** A dispatch gate over synthetic contexts, a fake provider, an in-memory ledger and a mutable clock. */
final class Gates {

    static final String RESERVATION = "res-1";
    static final Instant START = Instant.parse("2026-12-14T10:00:00Z");
    static final Set<Operation> READ_AND_TRANSLATE = EnumSet.of(Operation.TRANSLATE, Operation.GLOSSARY_LOOKUP,
            Operation.GLOSSARY_ENTRIES);

    final AtomicReference<PlanDispatchContext> context = new AtomicReference<>();
    final InMemoryReservationLedger ledger = new InMemoryReservationLedger();
    final MutableClock clock = new MutableClock(START);
    final PermitRegistry registry = new PermitRegistry(clock);
    final FakeProvider provider;
    final FakeGlossaries glossaries = new FakeGlossaries();
    boolean credential = true;
    final DispatchGate gate;
    final DispatchService service;

    Gates(ProviderSettings settings) {
        this(new FakeProvider(settings));
    }

    Gates(FakeProvider provider) {
        this.provider = provider;
        PlanContextSource source = id -> Optional.ofNullable(context.get()).filter(c -> c.plan().planId() == id);
        CredentialSource credentials = new CredentialSource() {
            @Override
            public boolean present(ProviderName name) {
                return credential;
            }

            @Override
            public Optional<Credential> read(ProviderName name) {
                return credential ? Optional.of(new Credential("synthetic-test-value")) : Optional.empty();
            }
        };
        this.gate = new DispatchGate(source, new ProviderBinding(provider, glossaries), credentials, ledger, registry,
                clock, DispatchSettings.DEFAULT);
        this.service = new DispatchService(gate, registry, clock);
    }

    Gates context(Contexts contexts) {
        context.set(contexts.build());
        return this;
    }

    PlanDispatchContext context() {
        return context.get();
    }

    RequestBuilder.Build build() {
        return new RequestBuilder(provider).build(context.get());
    }

    ProviderRequest request(int index) {
        return build().requests().get(index);
    }

    OptIn optIn(Set<Operation> operations) {
        return new OptIn(provider.settings().provider(), context.get().plan().planId(),
                context.get().plan().planDigest(), operations);
    }

    OptIn optIn() {
        return optIn(READ_AND_TRANSLATE);
    }

    Gates reserve(String amount, String currency) {
        return reserve(provider.settings().provider(), amount, currency);
    }

    Gates reserve(ProviderName scopeProvider, String amount, String currency) {
        ledger.reserve(new BudgetReservation(RESERVATION, new BudgetReservation.Scope(context.get().plan().planId(),
                context.get().plan().planDigest(), scopeProvider, Operation.TRANSLATE), currency,
                new BigDecimal(amount)));
        return this;
    }

    AuthorizationRequest translate(ProviderRequest request) {
        return AuthorizationRequest.translate(context.get().plan().planId(), context.get().plan().planDigest(),
                request.requestId(), optIn(), RESERVATION);
    }

    AuthorizationRequest operation(Operation operation, ProviderRequest request, OptIn optIn) {
        return new AuthorizationRequest(context.get().plan().planId(), context.get().plan().planDigest(), operation,
                request.requestId(), optIn, null, null, null, "glossary-1");
    }

    DispatchGate.Decision authorize(AuthorizationRequest request) {
        return gate.authorize(request);
    }

    static EstimateProfile.Role characterRole(String provider, String model, String perMillion, String currency) {
        return new EstimateProfile.Role(provider, model, new EstimateProfile.Price(PriceUnit.CHARACTER, currency,
                LocalDate.of(2026, 12, 1), new BigDecimal(perMillion), null, null), null, null);
    }

    static EstimateProfile.Role tokenRole(String provider, String model, String input, String output) {
        return new EstimateProfile.Role(provider, model, new EstimateProfile.Price(PriceUnit.TOKEN, "USD",
                LocalDate.of(2026, 12, 1), null, new BigDecimal(input), new BigDecimal(output)), null, null);
    }

    /** DeepL CHARACTER price of 400 per million: a 10-code-point request is 0.004000 EUR. */
    static EstimateProfile.Role deeplRole() {
        return characterRole("deepl", "quality_optimized", "400", "EUR");
    }

    /** Glossary operations prepared deterministically from the entry set, without any network. */
    static final class FakeGlossaries implements DeepLGlossaries {

        @Override
        public String contractVersion() {
            return "fake-glossary-v1";
        }

        @Override
        public GlossaryReply send(PreparedRequest prepared,
                com.github.denrzv.repertorytranslator.domain.provider.ConsumedPermit permit) {
            throw new AssertionError("the fake glossary client sends nothing");
        }

        @Override
        public PreparedRequest prepareLookup(ProviderRequest request) {
            return prepared(request, Operation.GLOSSARY_LOOKUP, PreparedRequest.GET, "/v3/glossaries", "");
        }

        @Override
        public PreparedRequest prepareEntries(ProviderRequest request, String glossaryId) {
            return prepared(request, Operation.GLOSSARY_ENTRIES, PreparedRequest.GET,
                    "/v3/glossaries/" + glossaryId + "/entries", "");
        }

        @Override
        public PreparedRequest prepareCreate(ProviderRequest request) {
            return prepared(request, Operation.GLOSSARY_CREATE, PreparedRequest.POST, "/v3/glossaries",
                    request.glossarySet().tsv());
        }

        private static PreparedRequest prepared(ProviderRequest request, Operation operation, String method,
                String path, String body) {
            return new PreparedRequest(request, operation, com.github.denrzv.repertorytranslator.domain.provider
                    .Destination.https("api.deepl.com", path), method, body.getBytes(StandardCharsets.UTF_8),
                    new FakeProvider(com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.deepl())
                            .settingsFingerprint(), 10 * 1024 * 1024);
        }
    }
}
