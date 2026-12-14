package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.provider.GateRefusal.Refusal;
import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
import com.github.denrzv.repertorytranslator.domain.provider.PreparedRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderSettingsFile;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code provider preview} (design D10). It reads the plan's dispatch context read-only, builds and prepares every
 * request with the provider's deterministic adapter and never sends: no opt-in, credential, reservation, glossary
 * lookup or connection is involved. It applies D9 conditions 2–3 for eligibility and the price-role check for
 * the reservation estimate.
 */
public final class ProviderPreviewService {

    private final ProviderStorage storage;
    private final PlanContextLoader loader;
    private final ProviderFactory factory;

    public ProviderPreviewService(ProviderStorage storage, PlanContextLoader loader, ProviderFactory factory) {
        this.storage = storage;
        this.loader = loader;
        this.factory = factory;
    }

    /** What to preview; {@code settings} is null for built-in settings. */
    public record Request(long planId, ProviderName provider, ProviderSettingsFile settings, boolean showPayload,
            Path workspace) {
    }

    public ProviderPreview preview(Request request) {
        ProviderSettingsFile settings = request.settings();
        if (settings == null && request.provider() != ProviderName.MOCK) {
            throw new InvalidRequest(request.provider().id() + " needs --settings <file>");
        }
        TranslationProvider provider = factory.create(request.provider(),
                settings == null ? ProviderSettingsFile.BUILT_IN : settings);
        PlanDispatchContext context = new WorkspacePlanContexts(storage, loader, request.workspace())
                .load(request.planId()).orElseThrow(() -> new InvalidRequest("unknown plan " + request.planId()));
        RequestBuilder.Build build = new RequestBuilder(provider).build(context);
        List<ProviderPreview.Request> requests = new ArrayList<>();
        for (ProviderRequest built : build.requests()) {
            requests.add(request(context, provider, built, request.showPayload()));
        }
        int eligible = (int) requests.stream().filter(ProviderPreview.Request::eligible).count();
        List<ProviderPreview.NotBuilt> notBuilt = build.unbuilt().stream()
                .map(u -> new ProviderPreview.NotBuilt(u.positions(), u.reason(), u.size(), u.limit())).toList();
        return new ProviderPreview(context.plan().planId(), context.plan().planDigest(), request.provider(),
                provider.contract().contractVersion(), provider.settingsFingerprint(), context.externalProcessing(),
                context.planProblems(), eligible, requests, notBuilt);
    }

    private static ProviderPreview.Request request(PlanDispatchContext context, TranslationProvider provider,
            ProviderRequest built, boolean showPayload) {
        PreparedRequest prepared = provider.prepare(built, null);
        List<Refusal> refusals = new ArrayList<>(context.planProblems());
        int items = 0;
        List<ProviderPreview.Gap> gaps = new ArrayList<>();
        for (RequestItem item : built.items()) {
            items += item.planPositions().size();
            refusals.addAll(context.itemProblems(item.planPositions(), !item.glossary().isEmpty(),
                    !item.hints().isEmpty()));
            gaps.addAll(gaps(item));
        }
        ReservationEstimate estimate = null;
        List<Refusal> costRefusals = List.of();
        if (provider.settings().provider() != ProviderName.MOCK) {
            ReservationEstimate.Result result = ReservationEstimate.of(context.translationRole(), provider.settings(),
                    prepared);
            estimate = result.estimate();
            costRefusals = result.refusals();
        }
        return new ProviderPreview.Request(built.requestId(), items, built.items().size(), provider.measure(built),
                refusals.isEmpty(), refusals.stream().distinct().toList(), gaps, glossary(built.glossarySet()),
                estimate, costRefusals, showPayload ? new String(prepared.body(), StandardCharsets.UTF_8) : null);
    }

    private static List<ProviderPreview.Gap> gaps(RequestItem item) {
        List<ProviderPreview.Gap> gaps = new ArrayList<>();
        if (item.omittedHints() > 0) {
            gaps.add(new ProviderPreview.Gap(item.key(), RequestItem.HINTS_NOT_SUPPORTED, item.omittedHints(),
                    List.of()));
        }
        if (!item.glossaryNotApplied().isEmpty()) {
            gaps.add(new ProviderPreview.Gap(item.key(), RequestItem.GLOSSARY_NOT_APPLIED,
                    item.glossaryNotApplied().size(), item.glossaryNotApplied().stream()
                            .map(RequestItem.NotApplied::cause).toList()));
        }
        return gaps;
    }

    private static ProviderPreview.Glossary glossary(GlossaryEntrySet set) {
        return set == null ? null : new ProviderPreview.Glossary(set.size(), set.contentDigest(), set.derivedName(),
                ProviderPreview.UNRESOLVED);
    }
}
