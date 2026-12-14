package com.github.denrzv.repertorytranslator.adapter.out.deepl;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.application.provider.AuthorizationRequest;
import com.github.denrzv.repertorytranslator.application.provider.Contexts;
import com.github.denrzv.repertorytranslator.application.provider.DispatchGate;
import com.github.denrzv.repertorytranslator.application.provider.DispatchService;
import com.github.denrzv.repertorytranslator.application.provider.GlossaryResolver;
import com.github.denrzv.repertorytranslator.application.provider.PermitRegistry;
import com.github.denrzv.repertorytranslator.application.provider.PlanDispatchContext;
import com.github.denrzv.repertorytranslator.application.provider.ProviderBinding;
import com.github.denrzv.repertorytranslator.application.provider.RequestBuilder;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.PriceUnit;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.OutcomeReason;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RefusalReason;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.support.InMemoryReservationLedger;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Task 5.2: content-verified DeepL glossary resolution against a loopback stub. */
class GlossaryResolverTest {

    private static final String GLOSSARIES = "/v3/glossaries";
    private static final String ID = "4c3b2a19-0000-4000-8000-000000000001";
    private static final List<String> SLEEP = List.of("Sleep");
    private static final List<EffectiveInput.Term> TERMS = List.of(ProviderFixtures.term("g2", "stitching pain",
            "колющая боль"), ProviderFixtures.term("g1", "burning", "жгучая"));
    private static final Set<Operation> ALL = EnumSet.allOf(Operation.class);
    private static final EstimateProfile.Role ROLE = new EstimateProfile.Role("deepl", "quality_optimized",
            new EstimateProfile.Price(PriceUnit.CHARACTER, "EUR", LocalDate.of(2026, 12, 1), new BigDecimal("20"),
                    null, null), null, null);

    private final DeepLStubs stubs = new DeepLStubs(new DeepLSettings(DeepLSettings.Plan.PRO, "quality_optimized",
            50, 131_072, true, 3, 1, 1, 2, 1_048_576));
    private final PlanDispatchContext context = Contexts.plan().role(ROLE).item(SLEEP, "burning", List.of(), TERMS)
            .build();
    private final PermitRegistry registry = new PermitRegistry(DeepLStubs.CLOCK);
    private final DispatchGate gate = new DispatchGate(id -> Optional.of(context), new ProviderBinding(
            stubs.provider, stubs.provider.glossaries()), new RecordingCredentials(), new InMemoryReservationLedger()
            .reserve(new BudgetReservation("res-1", new BudgetReservation.Scope(4, Contexts.DIGEST,
                    ProviderName.DEEPL, Operation.TRANSLATE), "EUR", BigDecimal.ONE)), registry, DeepLStubs.CLOCK,
            DispatchSettings.DEFAULT);
    private final DispatchService service = new DispatchService(gate, registry, DeepLStubs.CLOCK);
    private final GlossaryResolver resolver = new GlossaryResolver(gate, service, stubs.provider.glossaries(),
            DeepLStubs.CLOCK, 3);
    private final ProviderRequest request = new RequestBuilder(stubs.provider).build(context).requests().getFirst();
    private final GlossaryEntrySet set = request.glossarySet();

    @AfterEach
    void stop() {
        stubs.close();
    }

    private GlossaryResolver.Resolution resolve(Set<Operation> operations) {
        return resolver.resolve(new GlossaryResolver.Request(4, Contexts.DIGEST, request.requestId(), new OptIn(
                ProviderName.DEEPL, 4, Contexts.DIGEST, operations)));
    }

    private static String glossary(String id, String name, String source, String target, long count) {
        return "{\"glossary_id\":\"" + id + "\",\"name\":\"" + name + "\",\"dictionaries\":[{\"source_lang\":\""
                + source + "\",\"target_lang\":\"" + target + "\",\"entry_count\":" + count
                + "}],\"creation_time\":\"2026-12-01T00:00:00Z\"}";
    }

    private void list(String... glossaries) {
        stubs.server.stubFor(get(urlEqualTo(GLOSSARIES)).willReturn(okJson("{\"glossaries\":["
                + String.join(",", glossaries) + "]}")));
    }

    private void entries(String id, String tsv) {
        stubs.server.stubFor(get(urlEqualTo(GLOSSARIES + "/" + id + "/entries?source_lang=EN&target_lang=RU"))
                .willReturn(okJson("{\"dictionaries\":[{\"source_lang\":\"en\",\"target_lang\":\"ru\",\"entries\":"
                        + tsvJson(tsv) + ",\"entries_format\":\"tsv\"}]}")));
    }

    private static String tsvJson(String tsv) {
        return "\"" + tsv.replace("\t", "\\t").replace("\n", "\\n") + "\"";
    }

    private int requests(String method, String path) {
        return (int) stubs.server.getAllServeEvents().stream().filter(e -> e.getRequest().getMethod().getName()
                .equals(method) && e.getRequest().getUrl().startsWith(path)).count();
    }

    @Test
    void equalEntrySets() {
        GlossaryEntrySet reversed = GlossaryEntrySet.of("en", "ru", TERMS.reversed());

        assertThat(reversed.tsv()).isEqualTo(set.tsv());
        assertThat(reversed.contentDigest()).isEqualTo(set.contentDigest());
        assertThat(reversed.derivedName()).isEqualTo(set.derivedName()).startsWith("repertory-").hasSize(42);
        assertThat(set.tsv()).isEqualTo("burning\tжгучая\nstitching pain\tколющая боль\n");
    }

    @Test
    void conflictingSourceTermsAndTrailingWhitespaceAndUnsupportedPair() {
        PlanDispatchContext unrepresentable = Contexts.plan()
                .item(SLEEP, "a", List.of(), List.of(ProviderFixtures.term("g1", "stitching pain", "колющая боль"),
                        ProviderFixtures.term("g2", "stitching pain", "колотье")))
                .item(List.of("Head"), "b", List.of(), List.of(ProviderFixtures.term("g3", "burning ", "жгучая")))
                .build();
        PlanDispatchContext german = Contexts.plan().languages("en", "de")
                .item(SLEEP, "c", List.of(), List.of(ProviderFixtures.term("g4", "burning", "brennend"))).build();
        List<ProviderRequest> requests = new java.util.ArrayList<>(new RequestBuilder(stubs.provider)
                .build(unrepresentable).requests());
        requests.addAll(new RequestBuilder(stubs.provider).build(german).requests());

        assertThat(requests).allSatisfy(r -> {
            assertThat(r.glossarySet()).isNull();
            assertThat(new String(stubs.provider.prepare(r, null).body(), StandardCharsets.UTF_8))
                    .doesNotContain("glossary_id");
        });
        assertThat(requests).extracting(r -> r.items().getFirst().glossaryNotApplied().getFirst().cause())
                .containsExactly(GlossaryEntrySet.DUPLICATE_SOURCE_TERM, GlossaryEntrySet.INVALID_TERM,
                        GlossaryEntrySet.LANGUAGE_PAIR_UNSUPPORTED);
        stubs.server.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void existingGlossaryReusedAfterContentCheck() {
        list(glossary(ID, set.derivedName(), "en", "ru", 2), glossary("other-1", "repertory-other", "en", "ru", 2));
        entries(ID, "stitching pain\tколющая боль\nburning\tжгучая\n");

        GlossaryResolver.Resolution resolution = resolve(ALL);

        assertThat(resolution.verified()).as(String.valueOf(resolution)).isTrue();
        assertThat(resolution.glossary().glossaryId()).isEqualTo(ID);
        assertThat(resolution.sent()).containsEntry(Operation.GLOSSARY_LOOKUP, 1)
                .containsEntry(Operation.GLOSSARY_ENTRIES, 1).doesNotContainKey(Operation.GLOSSARY_CREATE);
        assertThat(requests("POST", GLOSSARIES)).isZero();
        assertThat(requests("GET", GLOSSARIES + "/" + ID)).isEqualTo(1);

        DispatchGate.Decision translation = gate.authorize(new AuthorizationRequest(4, Contexts.DIGEST,
                Operation.TRANSLATE, request.requestId(), new OptIn(ProviderName.DEEPL, 4, Contexts.DIGEST, ALL),
                "res-1", null, resolution.glossary(), null));
        assertThat(translation.issued()).as(String.valueOf(translation.refusal())).isTrue();
        assertThat(new String(translation.authorized().prepared().body(), StandardCharsets.UTF_8))
                .contains("\"glossary_id\":\"" + ID + "\"");
    }

    @Test
    void sameNameAndCountDifferentContent() {
        list(glossary(ID, set.derivedName(), "en", "ru", 2));
        entries(ID, "burning\tжгучая\nstitching pain\tколотье\n");

        GlossaryResolver.Resolution resolution = resolve(ALL);

        assertThat(resolution.verified()).isFalse();
        assertThat(resolution.reason()).isEqualTo(OutcomeReason.GLOSSARY_CONFLICT);
        assertThat(requests("POST", GLOSSARIES)).isZero();
    }

    @Test
    void severalMatchingNames() {
        String name = set.derivedName();
        list(glossary("a-1", name, "en", "ru", 2), glossary("a-2", name, "en", "ru", 2),
                glossary("a-3", name, "en", "ru", 2), glossary("a-4", name, "en", "ru", 2));

        GlossaryResolver.Resolution resolution = resolve(ALL);

        assertThat(resolution.reason()).isEqualTo(OutcomeReason.GLOSSARY_CONFLICT);
        assertThat(requests("GET", GLOSSARIES + "/")).as("no entries retrieved").isZero();
        assertThat(requests("POST", GLOSSARIES)).isZero();
    }

    @Test
    void glossaryCreationNeedsItsOwnPermit() {
        list();

        GlossaryResolver.Resolution resolution = resolve(EnumSet.of(Operation.TRANSLATE, Operation.GLOSSARY_LOOKUP,
                Operation.GLOSSARY_ENTRIES));

        assertThat(resolution.reason()).isEqualTo(GlossaryResolver.Resolution.REFUSED);
        assertThat(resolution.refusal().reasons()).containsExactly(RefusalReason.NO_OPT_IN);
        assertThat(requests("POST", GLOSSARIES)).isZero();
    }

    @Test
    void glossaryCreatedUnderItsPermit() {
        list();
        stubs.server.stubFor(post(urlEqualTo(GLOSSARIES)).willReturn(aResponse().withStatus(201)
                .withHeader("Content-Type", "application/json")
                .withBody(glossary(ID, set.derivedName(), "en", "ru", 2))));
        PreparedRequest permitted = stubs.provider.glossaries().prepareCreate(request);

        GlossaryResolver.Resolution resolution = resolve(ALL);

        assertThat(resolution.verified()).as(String.valueOf(resolution)).isTrue();
        assertThat(resolution.glossary().glossaryId()).isEqualTo(ID);
        stubs.server.verify(1, postRequestedFor(urlEqualTo(GLOSSARIES)).withRequestBody(equalTo(new String(
                permitted.body(), StandardCharsets.UTF_8))));
        assertThat(new String(permitted.body(), StandardCharsets.UTF_8)).contains("\"name\":\"" + set.derivedName(),
                "\"entries_format\":\"tsv\"");
        assertThat(resolution.sent()).containsEntry(Operation.GLOSSARY_CREATE, 1);
    }

    @Test
    void createdGlossaryMustMatch() {
        list();
        stubs.server.stubFor(post(urlEqualTo(GLOSSARIES)).willReturn(aResponse().withStatus(201)
                .withHeader("Content-Type", "application/json")
                .withBody(glossary(ID, set.derivedName(), "en", "ru", 3))));

        assertThat(resolve(ALL).reason()).isEqualTo(OutcomeReason.GLOSSARY_MISMATCH);
    }

    @Test
    void creationTimesOutAndNoBlindRecreation() {
        list();
        stubs.server.stubFor(post(urlEqualTo(GLOSSARIES)).willReturn(aResponse().withStatus(201)
                .withFixedDelay(3_000)));

        GlossaryResolver.Resolution first = resolve(ALL);
        GlossaryResolver.Resolution second = resolve(ALL);

        assertThat(first.failure().kind()).isEqualTo(FailureKind.AMBIGUOUS);
        assertThat(first.reason()).isEqualTo(OutcomeReason.GLOSSARY_CREATE_UNCERTAIN);
        assertThat(second.reason()).isEqualTo(OutcomeReason.GLOSSARY_CREATE_UNRESOLVED);
        assertThat(requests("POST", GLOSSARIES)).as("exactly one creation request").isEqualTo(1);
        assertThat(requests("POST", DeepLStubs.TRANSLATE)).as("no translation request").isZero();
        assertThat(second.sent()).containsEntry(Operation.GLOSSARY_LOOKUP, 1)
                .doesNotContainKey(Operation.GLOSSARY_CREATE);
    }

    @Test
    void concurrentResolutionsCreateTheGlossaryOnce() throws Exception {
        String created = "created";
        stubs.server.stubFor(get(urlEqualTo(GLOSSARIES)).inScenario(created).whenScenarioStateIs(Scenario.STARTED)
                .willReturn(okJson("{\"glossaries\":[]}")));
        stubs.server.stubFor(get(urlEqualTo(GLOSSARIES)).inScenario(created).whenScenarioStateIs(created)
                .willReturn(okJson("{\"glossaries\":[" + glossary(ID, set.derivedName(), "en", "ru", 2) + "]}")));
        stubs.server.stubFor(post(urlEqualTo(GLOSSARIES)).inScenario(created).willSetStateTo(created)
                .willReturn(aResponse().withStatus(201).withHeader("Content-Type", "application/json")
                        .withBody(glossary(ID, set.derivedName(), "en", "ru", 2)).withFixedDelay(300)));
        entries(ID, set.tsv());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<GlossaryResolver.Resolution>> futures = new ArrayList<>();
        List<GlossaryResolver.Resolution> resolutions = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return resolve(ALL);
                }));
            }
            start.countDown();
            for (Future<GlossaryResolver.Resolution> future : futures) {
                resolutions.add(future.get());
            }
        }

        assertThat(requests("POST", GLOSSARIES)).as("exactly one creation request").isEqualTo(1);
        assertThat(resolutions).allSatisfy(r -> {
            assertThat(r.verified()).as(String.valueOf(r)).isTrue();
            assertThat(r.glossary().glossaryId()).isEqualTo(ID);
        });
    }

    @Test
    void invalidSuccessfulCreationResponseIsUncertainAndNotRecreated() {
        list();
        stubs.server.stubFor(post(urlEqualTo(GLOSSARIES)).willReturn(aResponse().withStatus(201)
                .withHeader("Content-Type", "application/json").withBody("{\"unexpected\":true}")));

        GlossaryResolver.Resolution first = resolve(ALL);
        GlossaryResolver.Resolution second = resolve(ALL);

        assertThat(first.failure().kind()).isEqualTo(FailureKind.AMBIGUOUS);
        assertThat(first.reason()).isEqualTo(OutcomeReason.GLOSSARY_CREATE_UNCERTAIN);
        assertThat(second.reason()).isEqualTo(OutcomeReason.GLOSSARY_CREATE_UNRESOLVED);
        assertThat(requests("POST", GLOSSARIES)).as("exactly one creation request").isEqualTo(1);
    }

    @Test
    void mismatchingCreatedGlossaryIsNotRecreated() {
        list();
        stubs.server.stubFor(post(urlEqualTo(GLOSSARIES)).willReturn(aResponse().withStatus(201)
                .withHeader("Content-Type", "application/json")
                .withBody(glossary(ID, set.derivedName(), "en", "ru", 3))));

        assertThat(resolve(ALL).reason()).isEqualTo(OutcomeReason.GLOSSARY_MISMATCH);
        assertThat(resolve(ALL).reason()).isEqualTo(OutcomeReason.GLOSSARY_CREATE_UNRESOLVED);
        assertThat(requests("POST", GLOSSARIES)).as("exactly one creation request").isEqualTo(1);
    }

    @Test
    void creationRefusedByTheProviderMayBeAttemptedAgain() {
        list();
        stubs.server.stubFor(post(urlEqualTo(GLOSSARIES)).willReturn(aResponse().withStatus(400)));
        assertThat(resolve(ALL).failure().kind()).isEqualTo(FailureKind.REJECTED);

        stubs.server.stubFor(post(urlEqualTo(GLOSSARIES)).willReturn(aResponse().withStatus(201)
                .withHeader("Content-Type", "application/json")
                .withBody(glossary(ID, set.derivedName(), "en", "ru", 2))));

        assertThat(resolve(ALL).verified()).isTrue();
        assertThat(requests("POST", GLOSSARIES)).isEqualTo(2);
    }

    @Test
    void laterLookupMayReuseAGlossaryAfterAnAmbiguousCreation() {
        list();
        stubs.server.stubFor(post(urlEqualTo(GLOSSARIES)).willReturn(aResponse().withStatus(503)));
        assertThat(resolve(ALL).reason()).isEqualTo(OutcomeReason.GLOSSARY_CREATE_UNCERTAIN);

        list(glossary(ID, set.derivedName(), "en", "ru", 2));
        entries(ID, set.tsv());

        assertThat(resolve(ALL).verified()).isTrue();
    }

    @Test
    void glossaryLimitOnCreation() {
        list();
        stubs.server.stubFor(post(urlEqualTo(GLOSSARIES)).willReturn(aResponse().withStatus(456)));

        GlossaryResolver.Resolution resolution = resolve(ALL);

        assertThat(resolution.failure().kind()).isEqualTo(FailureKind.QUOTA_EXHAUSTED);
        assertThat(resolution.reason()).isEqualTo(OutcomeReason.GLOSSARY_LIMIT);
        assertThat(requests("POST", DeepLStubs.TRANSLATE)).isZero();
    }

    @Test
    void malformedListingIsInvalidOutput() {
        stubs.server.stubFor(get(urlPathMatching(GLOSSARIES)).willReturn(okJson("{\"glossaries\":[{}]}")));

        GlossaryResolver.Resolution resolution = resolve(ALL);

        assertThat(resolution.failure().kind()).isEqualTo(FailureKind.INVALID_OUTPUT);
        stubs.server.verify(1, getRequestedFor(urlEqualTo(GLOSSARIES)));
        assertThat(request.items()).extracting(RequestItem::glossary).allMatch(g -> g.size() == 2);
    }
}
