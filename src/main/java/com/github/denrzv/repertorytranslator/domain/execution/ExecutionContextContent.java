package com.github.denrzv.repertorytranslator.domain.execution;

import com.github.denrzv.repertorytranslator.domain.planning.EffectiveInput;
import com.github.denrzv.repertorytranslator.domain.planning.Route;
import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.planning.TranslationUnit;
import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderContract;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.domain.provider.RequestItem;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The frozen, digest-bound content of an execution context (execute-translation-runs, design D2). It holds the
 * ordered provider requests with their deterministic identities and plan-item mappings, every scheduled plan item,
 * every effective input with its frozen hints and glossary terms, the items the request builder could not build,
 * the complete redacted settings binding and the pinned pricing binding. The original profile file digest and the
 * canonical profile content digest are distinct values. The class is immutable, indexes requests, effective inputs
 * and plan items once, and never shows source text, hints, glossary terms or serialized bodies in {@link #toString}.
 */
public final class ExecutionContextContent {

    public static final String FORMAT = "execution-context-v1";
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");

    /** One scheduled plan item with its frozen unit, effective-input identity and segment-strategy binding. */
    public record PlanItem(int position, String rowKey, Route route, TranslationUnit unit, String effectiveInputId,
            String localApply, String remoteTranslation, String remoteVerification, String reuseText,
            List<String> reuseEvidenceIds, String flatParentRowKey, boolean segmentStrategy) {

        public PlanItem(int position, String rowKey, Route route, TranslationUnit unit, String effectiveInputId,
                String localApply, String remoteTranslation, String remoteVerification, String reuseText,
                List<String> reuseEvidenceIds) {
            this(position, rowKey, route, unit, effectiveInputId, localApply, remoteTranslation, remoteVerification,
                    reuseText, reuseEvidenceIds, null, false);
        }

        public PlanItem {
            Objects.requireNonNull(rowKey, "rowKey");
            Objects.requireNonNull(route, "route");
            Objects.requireNonNull(unit, "unit");
            Objects.requireNonNull(effectiveInputId, "effectiveInputId");
            Objects.requireNonNull(localApply, "localApply");
            Objects.requireNonNull(remoteTranslation, "remoteTranslation");
            Objects.requireNonNull(remoteVerification, "remoteVerification");
            reuseEvidenceIds = reuseEvidenceIds == null ? null : List.copyOf(reuseEvidenceIds);
            if (position < 1) {
                throw new IllegalArgumentException("plan item position must be at least 1");
            }
            if (flatParentRowKey != null && !segmentStrategy) {
                throw new IllegalArgumentException("only a segment-strategy plan item can have a parent row key");
            }
            if (segmentStrategy && unit.strategy() != Strategy.TREE_LABEL) {
                throw new IllegalArgumentException("a segment-strategy plan item is a tree-label unit");
            }
        }

        @Override
        public String toString() {
            return "PlanItem[position=" + position + ", route=" + route + ", effectiveInputId=" + effectiveInputId
                    + "]";
        }
    }

    /** One provider item (or shared effective-input group) the request builder could not build. */
    public record Unbuilt(List<Integer> positions, String effectiveInputId, String reason, long size, long limit) {

        public Unbuilt {
            positions = List.copyOf(positions);
            Objects.requireNonNull(effectiveInputId, "effectiveInputId");
            Objects.requireNonNull(reason, "reason");
            if (positions.isEmpty()) {
                throw new IllegalArgumentException("an unbuilt provider item lists at least one plan position");
            }
            if (reason.isBlank()) {
                throw new IllegalArgumentException("an unbuilt provider item needs a reason");
            }
            if (size < 0 || limit < 0) {
                throw new IllegalArgumentException("unbuilt sizes must not be negative");
            }
        }
    }

    private final long planId;
    private final String planDigest;
    private final String snapshotRef;
    private final boolean memoryOnly;
    private final long memoryRevision;
    private final int glossaryVersion;
    private final ProviderName provider;
    private final ProviderContract contract;
    private final String settingsFingerprint;
    private final String settingsContentDigest;
    private final String profileFileDigest;
    private final String profileContentDigest;
    private final List<PlanItem> planItems;
    private final List<EffectiveInput> effectiveInputs;
    private final List<ProviderRequest> requests;
    private final List<Unbuilt> unbuilt;
    private final Map<Integer, PlanItem> planItemByPosition;
    private final Map<String, EffectiveInput> effectiveInputById;
    private final Map<String, ProviderRequest> requestById;
    private final Map<Integer, String> requestIdByPlanPosition;

    public ExecutionContextContent(long planId, String planDigest, String snapshotRef, boolean memoryOnly,
            long memoryRevision, int glossaryVersion, ProviderName provider, ProviderContract contract,
            String settingsFingerprint, String settingsContentDigest, String profileFileDigest,
            String profileContentDigest, List<PlanItem> planItems, List<EffectiveInput> effectiveInputs,
            List<ProviderRequest> requests, List<Unbuilt> unbuilt) {
        if (planId < 1) {
            throw new IllegalArgumentException("planId must be at least 1");
        }
        requireDigest(planDigest, "planDigest");
        Objects.requireNonNull(snapshotRef, "snapshotRef");
        if (memoryRevision < 0 || glossaryVersion < 0) {
            throw new IllegalArgumentException("context pinned versions must not be negative");
        }
        this.provider = Objects.requireNonNull(provider, "provider");
        this.contract = Objects.requireNonNull(contract, "contract");
        if (contract.provider() != provider) {
            throw new IllegalArgumentException("the provider contract names another provider");
        }
        requireDigest(settingsFingerprint, "settingsFingerprint");
        requireDigest(settingsContentDigest, "settingsContentDigest");
        requireProfileDigests(profileFileDigest, profileContentDigest);
        this.planId = planId;
        this.planDigest = planDigest;
        this.snapshotRef = snapshotRef;
        this.memoryOnly = memoryOnly;
        this.memoryRevision = memoryRevision;
        this.glossaryVersion = glossaryVersion;
        this.settingsFingerprint = settingsFingerprint;
        this.settingsContentDigest = settingsContentDigest;
        this.profileFileDigest = profileFileDigest;
        this.profileContentDigest = profileContentDigest;
        this.effectiveInputs = List.copyOf(effectiveInputs);
        this.planItems = List.copyOf(planItems);
        this.requests = List.copyOf(requests);
        this.unbuilt = List.copyOf(unbuilt);
        this.effectiveInputById = indexEffectiveInputs(this.effectiveInputs);
        this.planItemByPosition = indexPlanItems(this.planItems, effectiveInputById);
        this.requestById = indexRequests(this.requests);
        this.requestIdByPlanPosition = indexRequestPositions(this.requests);
        validateRequestsAndUnbuilt();
    }

    private static Map<String, ProviderRequest> indexRequests(List<ProviderRequest> values) {
        Map<String, ProviderRequest> index = new LinkedHashMap<>();
        for (ProviderRequest request : values) {
            if (index.putIfAbsent(request.requestId(), request) != null) {
                throw new IllegalArgumentException("duplicate request ID " + request.requestId());
            }
        }
        return Collections.unmodifiableMap(index);
    }

    private static Map<Integer, String> indexRequestPositions(List<ProviderRequest> values) {
        Map<Integer, String> index = new HashMap<>();
        for (ProviderRequest request : values) {
            for (RequestItem item : request.items()) {
                for (int position : item.planPositions()) {
                    if (index.putIfAbsent(position, request.requestId()) != null) {
                        throw new IllegalArgumentException("plan item " + position + " is mapped more than once");
                    }
                }
            }
        }
        return Collections.unmodifiableMap(index);
    }

    private static void requireDigest(String value, String field) {
        if (value == null || !DIGEST.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " must be 64 lowercase hex digits");
        }
    }

    private static void requireProfileDigests(String fileDigest, String contentDigest) {
        if ((fileDigest == null) != (contentDigest == null)) {
            throw new IllegalArgumentException("pricing profile file and content digests must both be set or null");
        }
        if (fileDigest != null) {
            requireDigest(fileDigest, "profileFileDigest");
            requireDigest(contentDigest, "profileContentDigest");
        }
    }

    private static Map<String, EffectiveInput> indexEffectiveInputs(List<EffectiveInput> inputs) {
        Map<String, EffectiveInput> index = new LinkedHashMap<>();
        for (EffectiveInput input : inputs) {
            if (index.putIfAbsent(input.effectiveInputId(), input) != null) {
                throw new IllegalArgumentException("duplicate effective input " + input.effectiveInputId());
            }
        }
        return Collections.unmodifiableMap(index);
    }

    private Map<Integer, PlanItem> indexPlanItems(List<PlanItem> items, Map<String, EffectiveInput> inputs) {
        Map<Integer, PlanItem> index = new HashMap<>();
        Set<String> rowKeys = new HashSet<>();
        Set<String> usedInputs = new LinkedHashSet<>();
        for (int i = 0; i < items.size(); i++) {
            PlanItem item = items.get(i);
            if (item.position() != i + 1) {
                throw new IllegalArgumentException("plan items must occupy positions 1..N in order");
            }
            if (!rowKeys.add(item.rowKey())) {
                throw new IllegalArgumentException("duplicate plan row key at position " + item.position());
            }
            EffectiveInput input = inputs.get(item.effectiveInputId());
            if (input == null) {
                throw new IllegalArgumentException("plan item " + item.position() + " references an unknown effective"
                        + " input");
            }
            if (!input.unitId().equals(item.unit().unitId())) {
                throw new IllegalArgumentException("effective input and plan item unit differ at position "
                        + item.position());
            }
            index.put(item.position(), item);
            usedInputs.add(item.effectiveInputId());
        }
        if (!usedInputs.equals(inputs.keySet())) {
            throw new IllegalArgumentException("effective inputs must match the scheduled plan items exactly");
        }
        return Collections.unmodifiableMap(index);
    }

    private void validateRequestsAndUnbuilt() {
        Set<Integer> covered = new HashSet<>();
        Set<String> requestIds = new HashSet<>();
        for (int i = 0; i < requests.size(); i++) {
            ProviderRequest request = requests.get(i);
            validateRequest(request, i + 1, requestIds, covered);
        }
        for (Unbuilt entry : unbuilt) {
            validateUnbuilt(entry, covered);
        }
        for (PlanItem item : planItems) {
            if (item.route() == Route.PROVIDER && !covered.contains(item.position())) {
                throw new IllegalArgumentException("provider plan item " + item.position()
                        + " is not covered by any request or unbuilt entry");
            }
        }
    }

    private void validateRequest(ProviderRequest request, int ordinal, Set<String> requestIds, Set<Integer> covered) {
        if (request.provider() != provider) {
            throw new IllegalArgumentException("request " + request.requestId() + " names another provider");
        }
        if (request.ordinal() != ordinal) {
            throw new IllegalArgumentException("requests must be ordered by ordinal 1..N");
        }
        String expectedId = ProviderRequest.id(planDigest, provider, settingsFingerprint, ordinal);
        if (!expectedId.equals(request.requestId())) {
            throw new IllegalArgumentException("request identity does not match the deterministic rq-id-v1 rule");
        }
        if (!requestIds.add(request.requestId())) {
            throw new IllegalArgumentException("duplicate request ID " + request.requestId());
        }
        for (RequestItem item : request.items()) {
            validateRequestItem(request, item, covered);
        }
        if (request.glossarySet() != null) {
            RequestItem head = request.items().getFirst();
            GlossaryEntrySet derived = GlossaryEntrySet.of(head.sourceLanguage(), head.targetLanguage(),
                    head.glossary());
            if (!derived.equals(request.glossarySet())) {
                throw new IllegalArgumentException("request glossary set does not match its frozen entries");
            }
        }
    }

    private void validateRequestItem(ProviderRequest request, RequestItem item, Set<Integer> covered) {
        EffectiveInput input = effectiveInputById.get(item.effectiveInputId());
        if (input == null) {
            throw new IllegalArgumentException("request item references an unknown effective input");
        }
        if (item.planPositions().isEmpty() || !input.hints().containsAll(item.hints())) {
            throw new IllegalArgumentException("request item has invalid frozen hints or plan mappings");
        }
        if (!input.glossary().containsAll(item.glossary())) {
            throw new IllegalArgumentException("request item has invalid frozen glossary entries");
        }
        for (int position : item.planPositions()) {
            PlanItem planItem = planItemByPosition.get(position);
            if (planItem == null || planItem.route() != Route.PROVIDER
                    || !planItem.effectiveInputId().equals(item.effectiveInputId())) {
                throw new IllegalArgumentException("request " + request.requestId()
                        + " maps to an invalid plan item position");
            }
            if (!covered.add(position)) {
                throw new IllegalArgumentException("plan item " + position + " is mapped more than once");
            }
            if (!sameUnit(planItem.unit(), item)) {
                throw new IllegalArgumentException("request item does not match its frozen plan unit at position "
                        + position);
            }
        }
    }

    private static boolean sameUnit(TranslationUnit unit, RequestItem item) {
        return unit.sourceText().equals(item.source()) && unit.context().equals(item.context())
                && unit.strategy() == item.strategy() && unit.sourceLanguage().equals(item.sourceLanguage())
                && unit.targetLanguage().equals(item.targetLanguage());
    }

    private void validateUnbuilt(Unbuilt entry, Set<Integer> covered) {
        if (effectiveInputById.get(entry.effectiveInputId()) == null) {
            throw new IllegalArgumentException("unbuilt entry references an unknown effective input");
        }
        for (int position : entry.positions()) {
            PlanItem planItem = planItemByPosition.get(position);
            if (planItem == null || planItem.route() != Route.PROVIDER
                    || !planItem.effectiveInputId().equals(entry.effectiveInputId())) {
                throw new IllegalArgumentException("unbuilt entry maps to an invalid plan item position");
            }
            if (!covered.add(position)) {
                throw new IllegalArgumentException("plan item " + position + " is mapped more than once");
            }
        }
    }

    public String format() {
        return FORMAT;
    }

    public long planId() {
        return planId;
    }

    public String planDigest() {
        return planDigest;
    }

    public String snapshotRef() {
        return snapshotRef;
    }

    public boolean memoryOnly() {
        return memoryOnly;
    }

    public long memoryRevision() {
        return memoryRevision;
    }

    public int glossaryVersion() {
        return glossaryVersion;
    }

    public ProviderName provider() {
        return provider;
    }

    public ProviderContract contract() {
        return contract;
    }

    public String settingsFingerprint() {
        return settingsFingerprint;
    }

    public String settingsContentDigest() {
        return settingsContentDigest;
    }

    /** The SHA-256 of the original pricing profile file bytes pinned by the plan, or null. */
    public String profileFileDigest() {
        return profileFileDigest;
    }

    /** The SHA-256 of the canonical stored pricing profile content, or null. */
    public String profileContentDigest() {
        return profileContentDigest;
    }

    public List<PlanItem> planItems() {
        return planItems;
    }

    public List<EffectiveInput> effectiveInputs() {
        return effectiveInputs;
    }

    public List<ProviderRequest> requests() {
        return requests;
    }

    public List<Unbuilt> unbuilt() {
        return unbuilt;
    }

    public List<String> requestIds() {
        return requests.stream().map(ProviderRequest::requestId).toList();
    }

    public Optional<ProviderRequest> request(String requestId) {
        return Optional.ofNullable(requestById.get(requestId));
    }

    public Optional<PlanItem> planItem(int position) {
        return Optional.ofNullable(planItemByPosition.get(position));
    }

    public Optional<EffectiveInput> effectiveInput(String effectiveInputId) {
        return Optional.ofNullable(effectiveInputById.get(effectiveInputId));
    }

    /**
     * Every source-row mapping of one request, in plan order, even when several rows share one deduplicated
     * effective input within one request item.
     */
    public Map<Integer, String> sourceRowsForRequest(String requestId) {
        ProviderRequest request = requestById.get(requestId);
        if (request == null) {
            throw new IllegalArgumentException("unknown request " + requestId);
        }
        Map<Integer, String> rows = new java.util.TreeMap<>();
        request.items().forEach(item -> item.planPositions().forEach(position -> rows.put(position,
                planItemByPosition.get(position).rowKey())));
        return Collections.unmodifiableMap(new LinkedHashMap<>(rows));
    }

    /** The request ID that carries a provider plan item, if any. */
    public Optional<String> requestIdForPlanPosition(int position) {
        return Optional.ofNullable(requestIdByPlanPosition.get(position));
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof ExecutionContextContent that)) {
            return false;
        }
        return planId == that.planId && memoryOnly == that.memoryOnly && memoryRevision == that.memoryRevision
                && glossaryVersion == that.glossaryVersion && planDigest.equals(that.planDigest)
                && snapshotRef.equals(that.snapshotRef) && provider == that.provider
                && contract.equals(that.contract) && settingsFingerprint.equals(that.settingsFingerprint)
                && settingsContentDigest.equals(that.settingsContentDigest)
                && Objects.equals(profileFileDigest, that.profileFileDigest)
                && Objects.equals(profileContentDigest, that.profileContentDigest)
                && planItems.equals(that.planItems) && effectiveInputs.equals(that.effectiveInputs)
                && requests.equals(that.requests) && unbuilt.equals(that.unbuilt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(planId, planDigest, snapshotRef, memoryOnly, memoryRevision, glossaryVersion, provider,
                contract, settingsFingerprint, settingsContentDigest, profileFileDigest, profileContentDigest,
                planItems, effectiveInputs, requests, unbuilt);
    }

    @Override
    public String toString() {
        return "ExecutionContextContent[planId=" + planId + ", planDigest=" + planDigest + ", provider="
                + provider.id() + ", planItems=" + planItems.size() + ", requests=" + requests.size()
                + ", unbuilt=" + unbuilt.size() + ", context=<redacted>]";
    }
}
