package com.github.denrzv.repertorytranslator.application.provider;

import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.deepl;
import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.openai;
import static com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures.term;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Task 2.1: request building from stored plans. */
class RequestBuilderTest {

    private static final List<String> SLEEP_WAKING = List.of("Sleep", "Waking");

    private static RequestBuilder.Build deeplBuild(Contexts contexts) {
        return new RequestBuilder(new FakeProvider(deepl())).build(contexts.build());
    }

    @Test
    void sharedEffectiveInputSentOnce() {
        RequestBuilder.Build build = deeplBuild(Contexts.plan().item(SLEEP_WAKING, "early")
                .item(SLEEP_WAKING, "early"));

        assertThat(build.requests()).hasSize(1);
        assertThat(build.requests().getFirst().items()).hasSize(1);
        assertThat(build.requests().getFirst().items().getFirst().planPositions()).containsExactly(1, 2);
    }

    @Test
    void keysAreRequestLocal() {
        RequestBuilder.Build build = deeplBuild(Contexts.plan().item(List.of("Sleep"), "early")
                .item(List.of("Sleep"), "late").item(List.of("Head"), "pain").item(List.of("Head"), "heat"));

        assertThat(build.requests()).hasSize(2);
        for (ProviderRequest request : build.requests()) {
            assertThat(request.keys()).containsExactly("k1", "k2");
            assertThat(request.keyToInput().values()).doesNotHaveDuplicates()
                    .allMatch(id -> request.items().stream().anyMatch(i -> i.effectiveInputId().equals(id)));
        }
    }

    @Test
    void rebuiltRequestsAreIdentical() {
        Contexts contexts = Contexts.plan().item(SLEEP_WAKING, "early").item(SLEEP_WAKING, "late")
                .item(List.of("Head"), "pain");
        FakeProvider provider = new FakeProvider(deepl());
        RequestBuilder.Build first = new RequestBuilder(provider).build(contexts.build());
        RequestBuilder.Build second = new RequestBuilder(provider).build(contexts.build());

        assertThat(second.requests()).isEqualTo(first.requests());
        assertThat(second.requests().stream().map(r -> provider.prepare(r, null).payloadDigest()).toList())
                .isEqualTo(first.requests().stream().map(r -> provider.prepare(r, null).payloadDigest()).toList());
        assertThat(first.requests().get(0).requestId()).isEqualTo(ProviderRequest.id(Contexts.DIGEST,
                provider.settings().provider(), provider.settingsFingerprint(), 1));
    }

    @Test
    void omittedInputsRecorded() {
        RequestBuilder.Build build = deeplBuild(Contexts.plan().item(SLEEP_WAKING, "burning",
                List.of("жгучий", "жжение"), List.of(term("g1", "burning ", "жгучая"))));

        RequestItem item = build.requests().getFirst().items().getFirst();
        assertThat(item.omittedHints()).isEqualTo(2);
        assertThat(item.hints()).isEmpty();
        assertThat(item.glossary()).isEmpty();
        assertThat(item.glossaryNotApplied()).containsExactly(new RequestItem.NotApplied("g1",
                GlossaryEntrySet.INVALID_TERM));
        assertThat(build.requests().getFirst().glossarySet()).isNull();
    }

    @Test
    void openAiTransmitsHintsAndGlossary() {
        RequestBuilder.Build build = new RequestBuilder(new FakeProvider(openai("example-model")))
                .build(Contexts.plan().item(SLEEP_WAKING, "burning", List.of("жгучий"),
                        List.of(term("g1", "burning", "жгучая"))).item(List.of("Head"), "pain").build());

        assertThat(build.requests()).as("OpenAI groups by language pair only").hasSize(1);
        RequestItem item = build.requests().getFirst().items().getFirst();
        assertThat(item.hints()).containsExactly("жгучий");
        assertThat(item.omittedHints()).isZero();
        assertThat(item.glossary()).hasSize(1);
    }

    @Test
    void siblingsShareOneRequestAndDifferentContextsAreSplit() {
        RequestBuilder.Build build = deeplBuild(Contexts.plan().item(SLEEP_WAKING, "early")
                .item(SLEEP_WAKING, "late").item(SLEEP_WAKING, "frequent").item(List.of("Sleep", "Dreams"), "vivid"));

        assertThat(build.requests()).hasSize(2);
        assertThat(build.requests().get(0).items()).extracting(RequestItem::source)
                .containsExactly("early", "late", "frequent");
        assertThat(build.requests().get(0).items()).allMatch(i -> i.context().equals(SLEEP_WAKING));
        assertThat(build.requests().get(1).items()).extracting(RequestItem::source).containsExactly("vivid");
    }

    @Test
    void flatPathContextGroupsFlatPathsByChapter() {
        DeepLSettings d = deepl();
        DeepLSettings flat = new DeepLSettings(d.plan(), d.modelType(), d.maxTextsPerRequest(), d.maxRequestBytes(),
                d.glossaries(), d.maxGlossaryCandidates(), d.connectTimeoutSeconds(), d.requestTimeoutSeconds(),
                d.totalDeadlineSeconds(), d.responseCapBytes(), true);
        Contexts contexts = Contexts.plan().item(List.of(), "Sleep, deep")
                .item(List.of(), "Sleep, chill, during").item(List.of(), "Vertigo, morning");
        RequestBuilder.Build enabled = new RequestBuilder(new FakeProvider(flat)).build(contexts.build());

        assertThat(enabled.requests()).hasSize(2);
        assertThat(enabled.requests().get(0).items()).extracting(RequestItem::source)
                .containsExactly("Sleep, deep", "Sleep, chill, during");
        assertThat(enabled.requests().get(1).items()).extracting(RequestItem::source)
                .containsExactly("Vertigo, morning");
        RequestBuilder.Build disabled = deeplBuild(contexts);
        assertThat(disabled.requests()).singleElement().satisfies(request ->
                assertThat(request.items()).hasSize(3));
    }

    @Test
    void flatPathChapterKeepsParenthesizedCommasTogether() {
        DeepLSettings d = deepl();
        DeepLSettings flat = new DeepLSettings(d.plan(), d.modelType(), d.maxTextsPerRequest(), d.maxRequestBytes(),
                d.glossaries(), d.maxGlossaryCandidates(), d.connectTimeoutSeconds(), d.requestTimeoutSeconds(),
                d.totalDeadlineSeconds(), d.responseCapBytes(), true);
        RequestBuilder.Build build = new RequestBuilder(new FakeProvider(flat)).build(Contexts.plan()
                .item(List.of(), "Sleep (with, comma), deep")
                .item(List.of(), "Sleep (with, comma), chill")
                .item(List.of(), "Sleep, other").build());

        assertThat(build.requests()).hasSize(2);
        assertThat(build.requests().get(0).items()).extracting(RequestItem::source)
                .containsExactly("Sleep (with, comma), deep", "Sleep (with, comma), chill");
        assertThat(build.requests().get(1).items()).extracting(RequestItem::source).containsExactly("Sleep, other");
    }

    @Test
    void flatSegmentSiblingsShareOneRequestPerParentPath() {
        RequestBuilder.Build build = deeplBuild(Contexts.plan()
                .segment(List.of("Sleep, deep"), "menses, during")
                .segment(List.of("Sleep, deep"), "dinner, after")
                .segment(List.of("Sleep"), "deep"));

        assertThat(build.requests()).hasSize(2);
        assertThat(build.requests().get(0).items()).extracting(RequestItem::source)
                .containsExactly("menses, during", "dinner, after");
        assertThat(build.requests().get(0).items()).allMatch(i -> i.context().equals(List.of("Sleep, deep")));
        assertThat(build.requests().get(1).items()).extracting(RequestItem::source).containsExactly("deep");
        assertThat(build.requests().get(1).items().getFirst().context()).containsExactly("Sleep");
    }

    @Test
    void flatPathChapterContextDoesNotGroupFlatSegmentItems() {
        DeepLSettings d = deepl();
        DeepLSettings flat = new DeepLSettings(d.plan(), d.modelType(), d.maxTextsPerRequest(), d.maxRequestBytes(),
                d.glossaries(), d.maxGlossaryCandidates(), d.connectTimeoutSeconds(), d.requestTimeoutSeconds(),
                d.totalDeadlineSeconds(), d.responseCapBytes(), true);
        RequestBuilder.Build build = new RequestBuilder(new FakeProvider(flat)).build(Contexts.plan()
                .segment(List.of(), "Sleep").segment(List.of(), "Vertigo").build());

        assertThat(build.requests()).singleElement().satisfies(request ->
                assertThat(request.items()).extracting(RequestItem::source).containsExactly("Sleep", "Vertigo"));
    }

    @Test
    void flatSegmentItemsWithDifferentParentsAreSplitEvenWithFlatPathContext() {
        DeepLSettings d = deepl();
        DeepLSettings flat = new DeepLSettings(d.plan(), d.modelType(), d.maxTextsPerRequest(), d.maxRequestBytes(),
                d.glossaries(), d.maxGlossaryCandidates(), d.connectTimeoutSeconds(), d.requestTimeoutSeconds(),
                d.totalDeadlineSeconds(), d.responseCapBytes(), true);
        RequestBuilder.Build build = new RequestBuilder(new FakeProvider(flat)).build(Contexts.plan()
                .segment(List.of("Sleep"), "deep").segment(List.of("Sleep, deep"), "during").build());

        assertThat(build.requests()).hasSize(2);
    }

    @Test
    void glossarySetsSplitDeepLGroups() {
        RequestBuilder.Build build = deeplBuild(Contexts.plan()
                .item(SLEEP_WAKING, "burning", List.of(), List.of(term("g1", "burning", "жгучая")))
                .item(SLEEP_WAKING, "late"));

        assertThat(build.requests()).hasSize(2);
        assertThat(build.requests().get(0).glossarySet()).isNotNull();
        assertThat(build.requests().get(0).items().getFirst().glossary()).hasSize(1);
        assertThat(build.requests().get(1).glossarySet()).isNull();
    }

    @Test
    void fiftyOneSiblings() {
        Contexts contexts = Contexts.plan();
        for (int i = 0; i < 51; i++) {
            contexts.item(SLEEP_WAKING, "label " + i);
        }
        RequestBuilder.Build build = deeplBuild(contexts);

        assertThat(build.requests()).extracting(r -> r.items().size()).containsExactly(50, 1);
        assertThat(build.requests().get(0).items().getFirst().source()).isEqualTo("label 0");
        assertThat(build.requests().get(1).items().getFirst().source()).isEqualTo("label 50");
        assertThat(build.requests()).extracting(ProviderRequest::ordinal).containsExactly(1, 2);
    }

    @Test
    void oversizedItemReportedNotTruncated() {
        DeepLSettings d = deepl();
        DeepLSettings small = new DeepLSettings(d.plan(), d.modelType(), 50, 40, true, 3, 10, 60, 90, 1024);
        String big = "x".repeat(100);
        RequestBuilder.Build build = new RequestBuilder(new FakeProvider(small))
                .build(Contexts.plan().item(List.of("Sleep"), "a").item(List.of("Sleep"), big)
                        .item(List.of("Sleep"), "b").build());

        assertThat(build.unbuilt()).singleElement().satisfies(u -> {
            assertThat(u.reason()).isEqualTo(RequestBuilder.OVERSIZED);
            assertThat(u.size()).isGreaterThan(40);
            assertThat(u.limit()).isEqualTo(40);
            assertThat(u.positions()).containsExactly(2);
        });
        assertThat(build.requests()).flatExtracting(ProviderRequest::items).extracting(RequestItem::source)
                .containsExactly("a", "b");
    }

    @Test
    void sizeLimitSplitsAGroup() {
        DeepLSettings d = deepl();
        DeepLSettings small = new DeepLSettings(d.plan(), d.modelType(), 50, 25, true, 3, 10, 60, 90, 1024);
        RequestBuilder.Build build = new RequestBuilder(new FakeProvider(small))
                .build(Contexts.plan().item(List.of("S"), "aaaa").item(List.of("S"), "bbbb").item(List.of("S"), "cccc")
                        .build());

        FakeProvider provider = new FakeProvider(small);
        assertThat(build.requests()).allMatch(r -> provider.measure(r) <= 25);
        assertThat(build.requests()).flatExtracting(ProviderRequest::items).extracting(RequestItem::source)
                .containsExactly("aaaa", "bbbb", "cccc");
        assertThat(build.requests().size()).isGreaterThan(1);
    }

    @Test
    void blockedItemsNeverBecomeRequests() {
        String blocked = DispatchEligibility.blocked(DispatchEligibility.EXTERNAL_PROCESSING_NOT_PERMITTED);
        RequestBuilder.Build build = deeplBuild(Contexts.plan()
                .add(List.of("Sleep"), "early", List.of(), List.of(), blocked, List.of(), List.of())
                .add(List.of("Sleep"), "late", List.of(), List.of(), blocked, List.of(), List.of()));

        assertThat(build.requests()).isEmpty();
        assertThat(build.unbuilt()).extracting(RequestBuilder.Unbuilt::reason)
                .containsExactly(DispatchEligibility.EXTERNAL_PROCESSING_NOT_PERMITTED,
                        DispatchEligibility.EXTERNAL_PROCESSING_NOT_PERMITTED);
    }

    @Test
    void requestIdsDependOnTheStoredPlanNotOnCurrentRights() {
        RequestBuilder.Build permitted = deeplBuild(Contexts.plan().item(List.of("Sleep"), "early")
                .item(List.of("Head"), "late"));
        RequestBuilder.Build withdrawn = deeplBuild(Contexts.plan().right(
                com.github.denrzv.repertorytranslator.domain.source.RightsDecision.DENIED)
                .item(List.of("Sleep"), "early").item(List.of("Head"), "late"));

        assertThat(withdrawn.requests()).extracting(ProviderRequest::requestId)
                .hasSize(2).containsExactlyElementsOf(permitted.requests().stream()
                        .map(ProviderRequest::requestId).toList());
        assertThat(withdrawn.unbuilt()).isEmpty();
    }

    @Test
    void glossaryAllowanceIsBudgeted() {
        FakeProvider provider = new FakeProvider(deepl());
        ProviderRequest request = deeplBuild(Contexts.plan()
                .item(SLEEP_WAKING, "burning", List.of(), List.of(term("g1", "burning", "жгучая")))).requests()
                .getFirst();
        PreparedRequest prepared = provider.prepare(request, null);
        assertThat(provider.measure(request)).isEqualTo(prepared.bodyBytes() + FakeProvider.GLOSSARY_ALLOWANCE);
    }
}
