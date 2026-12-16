package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.planning.ProfileReader;
import com.github.denrzv.repertorytranslator.application.planning.StoredPlan;
import com.github.denrzv.repertorytranslator.application.provider.PlanContextLoader;
import com.github.denrzv.repertorytranslator.application.provider.PlanDispatchContext;
import com.github.denrzv.repertorytranslator.application.provider.ProviderFactory;
import com.github.denrzv.repertorytranslator.application.provider.ProviderQueries;
import com.github.denrzv.repertorytranslator.application.provider.ProviderSettingsReader;
import com.github.denrzv.repertorytranslator.application.provider.RequestBuilder;
import com.github.denrzv.repertorytranslator.application.provider.StoredPlanItem;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.SettingsFingerprint;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Builds the immutable execution context once from a published stored plan and the provider's deterministic M4
 * {@link RequestBuilder} (execute-translation-runs, design D2). It freezes the ordered requests with their
 * {@code rq-id-v1} identities, every plan-item and effective-input mapping (including all source rows behind a
 * deduplicated effective input), the frozen hints and glossary entries, the complete redacted effective settings
 * and both pricing profile digests: the original profile file digest and the canonical content digest.
 * Rebuilding with equal plan and settings gives byte-identical context JSON and the same digest.
 */
public final class ExecutionContextBuilder {

    /** Which published plan and provider settings to build; {@code settings} is null for built-in mock settings. */
    public record Request(long planId, String expectedPlanDigest, ProviderName provider,
            ProviderSettingsFile settings) {

        public Request {
            if (planId < 1) {
                throw new IllegalArgumentException("planId must be at least 1");
            }
            Objects.requireNonNull(provider, "provider");
        }

        public Request(long planId, ProviderName provider, ProviderSettingsFile settings) {
            this(planId, null, provider, settings);
        }
    }

    /** The built context and the persisted settings/pricing bindings Group 4 writes with the run. */
    public record Build(ExecutionContext context, ExecutionContextContent content, String settingsJson,
            String settingsFingerprint, String contractVersion, String profileDigest) {

        /** The SHA-256 of the original pricing profile file bytes, or null. */
        public String profileFileDigest() {
            return content.profileFileDigest();
        }

        /** The SHA-256 of the canonical stored pricing profile content, or null. */
        public String profileContentDigest() {
            return content.profileContentDigest();
        }
    }

    private final ProviderFactory factory;
    private final ProfileReader profiles;
    private final ProviderSettingsReader settingsReader;
    private final ExecutionContextCodec codec;

    public ExecutionContextBuilder(ProviderFactory factory, ProfileReader profiles,
            ProviderSettingsReader settingsReader, ExecutionContextCodec codec) {
        this.factory = Objects.requireNonNull(factory, "factory");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.settingsReader = Objects.requireNonNull(settingsReader, "settingsReader");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    public Build build(ProviderQueries queries, Request request) {
        Objects.requireNonNull(queries, "queries");
        Objects.requireNonNull(request, "request");
        return queries.consistent(() -> buildConsistent(queries, request));
    }

    private Build buildConsistent(ProviderQueries queries, Request request) {
        ProviderSettingsFile settings = settings(request);
        StoredPlan stored = queries.plan(request.planId())
                .orElseThrow(() -> new InvalidRequest("unknown plan " + request.planId()));
        checkExpectedDigest(request, stored.planDigest());
        PlanDispatchContext dispatch = new PlanContextLoader(profiles).load(queries, request.planId())
                .orElseThrow(() -> new InvalidRequest("unknown plan " + request.planId()));
        List<StoredPlanItem> storedItems = queries.planItems(request.planId());
        if (storedItems.size() != stored.itemCount()) {
            throw new IllegalStateException("published plan " + request.planId()
                    + " does not have its declared item count");
        }
        TranslationProvider provider = factory.create(request.provider(), settings);
        RequestBuilder.Build built = new RequestBuilder(provider).build(dispatch);
        EffectiveInputs inputs = effectiveInputs(storedItems);
        CodecResults codecResults = encodeAndVerify(provider, settings, dispatch, storedItems, inputs, built);
        ExecutionContextContent content = codecResults.content();
        String json = codec.encode(content);
        ExecutionContext context = new ExecutionContext(content.planId(), content.planDigest(), json,
                ExecutionContext.sha256(json));
        ExecutionContextContent decoded = codec.decode(context.contextJson());
        if (!decoded.equals(content)) {
            throw new IllegalStateException("the execution context does not round-trip identically");
        }
        return new Build(context, content, codecResults.settingsJson(), content.settingsFingerprint(),
                content.contract().contractVersion(), runProfileDigest(provider, dispatch.plan(),
                        content.profileFileDigest()));
    }

    private ProviderSettingsFile settings(Request request) {
        if (request.settings() != null) {
            return request.settings();
        }
        if (request.provider() != ProviderName.MOCK) {
            throw new InvalidRequest(request.provider().id() + " needs --settings <file>");
        }
        return ProviderSettingsFile.BUILT_IN;
    }

    private static void checkExpectedDigest(Request request, String planDigest) {
        if (request.expectedPlanDigest() != null && !request.expectedPlanDigest().equals(planDigest)) {
            throw new InvalidRequest("the plan digest does not match the expected digest");
        }
    }

    private record EffectiveInputs(List<EffectiveInput> inputs) {
    }

    private record CodecResults(ExecutionContextContent content, String settingsJson) {
    }

    private EffectiveInputs effectiveInputs(List<StoredPlanItem> items) {
        Map<String, EffectiveInput> byId = new LinkedHashMap<>();
        for (StoredPlanItem item : items) {
            EffectiveInput existing = byId.putIfAbsent(item.input().effectiveInputId(), item.input());
            if (existing != null && !existing.equals(item.input())) {
                throw new IllegalStateException("stored effective input " + item.input().effectiveInputId()
                        + " has conflicting content");
            }
        }
        return new EffectiveInputs(List.copyOf(byId.values()));
    }

    private CodecResults encodeAndVerify(TranslationProvider provider, ProviderSettingsFile settings,
            PlanDispatchContext dispatch, List<StoredPlanItem> storedItems, EffectiveInputs inputs,
            RequestBuilder.Build built) {
        String settingsJson = settingsReader.canonicalJson(settings);
        ProviderSettingsFile parsed = settingsReader.parse(settingsJson);
        if (!parsed.equals(settings) || !settingsReader.canonicalJson(parsed).equals(settingsJson)) {
            throw new IllegalStateException("the canonical settings content does not preserve the effective settings");
        }
        String fingerprint = provider.settingsFingerprint();
        String derived = SettingsFingerprint.of(provider.contract(), provider.settings(), parsed.dispatch());
        if (!derived.equals(fingerprint)) {
            throw new IllegalStateException("the provider settings fingerprint does not match the canonical content");
        }
        Pricing pricing = pricing(dispatch.plan());
        ExecutionContextContent content = new ExecutionContextContent(dispatch.plan().planId(),
                dispatch.plan().planDigest(), dispatch.plan().snapshotRef(), dispatch.plan().memoryOnly(),
                dispatch.plan().memoryRevision(), dispatch.plan().glossaryVersion(), provider.settings().provider(),
                provider.contract(), fingerprint, ExecutionContext.sha256(settingsJson), pricing.fileDigest(),
                pricing.contentDigest(), planItems(storedItems), inputs.inputs(), built.requests(),
                unbuilt(built.unbuilt()));
        return new CodecResults(content, settingsJson);
    }

    private record Pricing(String fileDigest, String contentDigest) {
    }

    private Pricing pricing(com.github.denrzv.repertorytranslator.application.provider.DispatchPlan plan) {
        if (plan.profileJson() == null) {
            if (plan.profileSha256() != null) {
                throw new IllegalStateException("the published plan pins a profile digest without profile content");
            }
            return new Pricing(null, null);
        }
        if (plan.profileSha256() == null) {
            throw new IllegalStateException("the published plan has pricing content without its file digest");
        }
        ProfileReader.LoadedProfile profile = profiles.parse(plan.profileJson());
        if (!profile.canonicalJson().equals(plan.profileJson())) {
            throw new IllegalStateException("the persisted canonical pricing profile content is not canonical");
        }
        return new Pricing(plan.profileSha256(), profile.sha256());
    }

    private static List<ExecutionContextContent.PlanItem> planItems(List<StoredPlanItem> items) {
        List<ExecutionContextContent.PlanItem> result = new ArrayList<>(items.size());
        for (StoredPlanItem item : items) {
            result.add(new ExecutionContextContent.PlanItem(item.position(), item.rowKey(), item.route(),
                    item.unit(), item.input().effectiveInputId(), item.localApply(), item.remoteTranslation(),
                    item.remoteVerification(), item.reuseText(), item.reuseEvidenceIds(),
                    item.flatParentRowKey(), item.segmentStrategy()));
        }
        return result;
    }

    private static List<ExecutionContextContent.Unbuilt> unbuilt(List<RequestBuilder.Unbuilt> unbuilt) {
        return unbuilt.stream().map(entry -> new ExecutionContextContent.Unbuilt(entry.positions(),
                entry.effectiveInputId(), entry.reason(), entry.size(), entry.limit())).toList();
    }

    private static String runProfileDigest(TranslationProvider provider,
            com.github.denrzv.repertorytranslator.application.provider.DispatchPlan plan,
            String profileFileDigest) {
        if (provider.settings().provider() == ProviderName.MOCK || plan.memoryOnly()
                || plan.profileJson() == null) {
            return null;
        }
        return profileFileDigest;
    }
}
