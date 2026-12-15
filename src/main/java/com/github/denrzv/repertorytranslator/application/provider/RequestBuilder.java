package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.planning.DispatchEligibility;
import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import com.github.denrzv.repertorytranslator.domain.text.TopLevelSegments;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Builds provider requests from a stored plan (design D2). It reads the plan's {@code PROVIDER} items in plan
 * order, keeps those whose stored remote translation is {@code ELIGIBLE}, keeps one request item per distinct
 * effective input, groups by the provider's grouping key (DeepL: language pair, verbatim ancestor chain and
 * glossary set; OpenAI and mock: language pair), takes groups in the order of their first item and splits each by
 * the item and size limits. An item that alone exceeds a limit is {@code OVERSIZED} and never truncated. Keys are
 * {@code k1…kN} per request and request IDs are {@code rq-id-v1}, so a rebuild finds the same requests. Current
 * rights, evidence and glossary approval are checked by the gate and the preview, not here, so request IDs depend
 * only on the stored plan and the settings.
 */
public final class RequestBuilder {

    public static final String OVERSIZED = "OVERSIZED";
    public static final String GLOSSARIES_DISABLED = "GLOSSARIES_DISABLED";
    private static final String DRAFT_ID = "draft";
    private static final String CHAPTER_KEY = "\u0000chapter:";

    /** The requests of a build and the plan items that did not become request items, with their reason. */
    public record Build(List<ProviderRequest> requests, List<Unbuilt> unbuilt) {

        public Build {
            requests = List.copyOf(requests);
            unbuilt = List.copyOf(unbuilt);
        }

        public java.util.Optional<ProviderRequest> request(String requestId) {
            return requests.stream().filter(r -> r.requestId().equals(requestId)).findFirst();
        }
    }

    /** Plan items not built into any request: their positions, effective input, reason and, if oversized, sizes. */
    public record Unbuilt(List<Integer> positions, String effectiveInputId, String reason, long size, long limit) {

        public Unbuilt {
            positions = List.copyOf(positions);
        }
    }

    private record Draft(RequestItem item, String groupKey, GlossaryEntrySet glossary) {
    }

    private final TranslationProvider provider;

    public RequestBuilder(TranslationProvider provider) {
        this.provider = Objects.requireNonNull(provider, "provider");
    }

    public Build build(PlanDispatchContext context) {
        ProviderName name = provider.settings().provider();
        List<Unbuilt> unbuilt = new ArrayList<>();
        Map<String, List<Integer>> positions = new LinkedHashMap<>();
        Map<String, DispatchItem> first = new LinkedHashMap<>();
        for (PlanDispatchContext.ContextItem contextItem : context.items()) {
            DispatchItem item = contextItem.item();
            if (!DispatchEligibility.ELIGIBLE.equals(item.remoteTranslation())) {
                String reason = DispatchEligibility.reason(item.remoteTranslation());
                unbuilt.add(new Unbuilt(List.of(item.position()), item.input().effectiveInputId(),
                        reason == null ? item.remoteTranslation() : reason, 0, 0));
                continue;
            }
            String id = item.input().effectiveInputId();
            positions.computeIfAbsent(id, k -> new ArrayList<>()).add(item.position());
            first.putIfAbsent(id, item);
        }
        Map<String, List<Draft>> groups = new LinkedHashMap<>();
        first.forEach((id, item) -> {
            Draft draft = draft(name, item, positions.get(id));
            groups.computeIfAbsent(draft.groupKey(), k -> new ArrayList<>()).add(draft);
        });
        List<ProviderRequest> requests = new ArrayList<>();
        String fingerprint = provider.settingsFingerprint();
        for (List<Draft> group : groups.values()) {
            split(context, name, fingerprint, group, requests, unbuilt);
        }
        return new Build(requests, unbuilt);
    }

    private Draft draft(ProviderName name, DispatchItem item, List<Integer> positions) {
        EffectiveInput input = item.input();
        String pair = item.unit().sourceLanguage() + ">" + item.unit().targetLanguage();
        if (name != ProviderName.DEEPL) {
            RequestItem built = new RequestItem(DRAFT_ID, input.effectiveInputId(), item.unit().sourceLanguage(),
                    item.unit().targetLanguage(), item.unit().strategy(), item.unit().sourceText(),
                    item.unit().context(), input.glossary(), input.hints(), 0, List.of(), positions);
            return new Draft(built, pair, null);
        }
        GlossaryEntrySet set = input.glossary().isEmpty() ? null
                : GlossaryEntrySet.of(item.unit().sourceLanguage(), item.unit().targetLanguage(), input.glossary());
        String cause = glossaryCause(set);
        GlossaryEntrySet applied = set != null && cause == null ? set : null;
        List<RequestItem.NotApplied> notApplied = cause == null ? List.of()
                : input.glossary().stream().map(t -> new RequestItem.NotApplied(t.entryId(), cause)).toList();
        RequestItem built = new RequestItem(DRAFT_ID, input.effectiveInputId(), item.unit().sourceLanguage(),
                item.unit().targetLanguage(), item.unit().strategy(), item.unit().sourceText(), item.unit().context(),
                applied == null ? List.of() : input.glossary(), List.of(), input.hints().size(), notApplied,
                positions);
        String key = pair + "\u0000" + String.join("\u0001", item.unit().context()) + "\u0000"
                + item.unit().strategy() + "\u0000" + (applied == null ? "" : applied.contentDigest());
        if (item.unit().strategy() == Strategy.FLAT_PATH
                && ((DeepLSettings) provider.settings()).flatPathContext()) {
            String chapter = TopLevelSegments.split(item.unit().sourceText()).getFirst();
            key += CHAPTER_KEY + chapter;
        }
        return new Draft(built, key, applied);
    }

    private String glossaryCause(GlossaryEntrySet set) {
        if (set == null) {
            return null;
        }
        if (!((DeepLSettings) provider.settings()).glossaries()) {
            return GLOSSARIES_DISABLED;
        }
        return set.problem();
    }

    private void split(PlanDispatchContext context, ProviderName name, String fingerprint, List<Draft> group,
            List<ProviderRequest> requests, List<Unbuilt> unbuilt) {
        int maxItems = provider.settings().maxItemsPerRequest();
        long maxBytes = provider.settings().maxRequestBytes();
        int start = 0;
        while (start < group.size()) {
            long single = measure(name, group.subList(start, start + 1));
            if (single > maxBytes) {
                Draft draft = group.get(start);
                unbuilt.add(new Unbuilt(draft.item().planPositions(), draft.item().effectiveInputId(), OVERSIZED,
                        single, maxBytes));
                start++;
                continue;
            }
            int count = largestFitting(name, group, start, Math.min(maxItems, group.size() - start), maxBytes);
            int ordinal = requests.size() + 1;
            requests.add(request(ProviderRequest.id(context.plan().planDigest(), name, fingerprint, ordinal), name,
                    ordinal, group.subList(start, start + count)));
            start += count;
        }
    }

    /** The largest count in [1, upper] whose request fits; sizes grow with the count, so a binary search works. */
    private int largestFitting(ProviderName name, List<Draft> group, int start, int upper, long maxBytes) {
        int low = 1;
        int high = upper;
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (measure(name, group.subList(start, start + middle)) <= maxBytes) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low;
    }

    private long measure(ProviderName name, List<Draft> drafts) {
        return provider.measure(request(DRAFT_ID, name, 0, drafts));
    }

    private static ProviderRequest request(String id, ProviderName name, int ordinal, List<Draft> drafts) {
        List<RequestItem> items = new ArrayList<>(drafts.size());
        for (int i = 0; i < drafts.size(); i++) {
            items.add(drafts.get(i).item().withKey(ProviderRequest.key(i + 1)));
        }
        RequestItem head = items.getFirst();
        return new ProviderRequest(id, name, ordinal, head.sourceLanguage(), head.targetLanguage(), items,
                drafts.getFirst().glossary());
    }
}
