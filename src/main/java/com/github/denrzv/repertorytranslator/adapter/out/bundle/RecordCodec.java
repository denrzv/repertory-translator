package com.github.denrzv.repertorytranslator.adapter.out.bundle;

import static com.github.denrzv.repertorytranslator.adapter.out.bundle.BundleFields.*;

import com.github.denrzv.repertorytranslator.application.interchange.BundleRecord;
import com.github.denrzv.repertorytranslator.domain.memory.DecisionKind;
import com.github.denrzv.repertorytranslator.domain.memory.Evidence;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlag;
import com.github.denrzv.repertorytranslator.domain.memory.EvidenceFlagger;
import com.github.denrzv.repertorytranslator.domain.memory.Origin;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseScope;
import com.github.denrzv.repertorytranslator.domain.memory.UpstreamClass;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import com.github.denrzv.repertorytranslator.domain.source.Rights;
import com.github.denrzv.repertorytranslator.domain.source.RightsDecision;
import com.github.denrzv.repertorytranslator.domain.source.SnapshotRef;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Converts one evidence record to and from its JSON object with a fixed field order. Decoding is strict: exact
 * field sets and types, known enum names, a canonical evidence ID computed only through {@code EvidenceId}, an
 * upstream class equal to the tag's class, known rule versions and flags in name order without repeats, and the
 * mandatory {@code tm-evidence-v1} assessment.
 */
final class RecordCodec {

    private static final Set<String> RECORD = Set.of(EVIDENCE_ID, ORIGIN, QUALITY, DATASET_ID, SNAPSHOT_REF,
            ROW_KEY, NATIVE_ID, SOURCE_LANGUAGE, TARGET_LANGUAGE, PATH_KIND, SOURCE_SCOPE, SOURCE_TEXT, CONTEXT,
            TARGET_TEXT, UPSTREAM_TAG, UPSTREAM_CLASS, REUSE_SCOPE, RIGHTS, ASSESSMENTS, DECISIONS);
    private static final Set<String> RIGHTS_FIELDS = Set.of(EXTERNAL_PROCESSING, CROSS_DATASET_REUSE,
            REDISTRIBUTION);
    private static final Set<String> ASSESSMENT = Set.of(RULE, FLAGS);
    private static final Set<String> DECISION = Set.of(KIND, REASON, DECIDED_AT);
    private static final Set<String> RULES = Set.of(EvidenceFlagger.VERSION);

    private RecordCodec() {
    }

    static ObjectNode encode(ObjectMapper mapper, BundleRecord rec) {
        Evidence e = rec.evidence();
        ObjectNode node = mapper.createObjectNode();
        node.put(EVIDENCE_ID, e.evidenceId());
        node.put(ORIGIN, e.origin().name());
        node.put(QUALITY, BundleRecord.QUALITY);
        node.put(DATASET_ID, e.location().dataset().value());
        node.put(SNAPSHOT_REF, e.location().snapshotRef());
        node.put(ROW_KEY, e.location().rowKey());
        switch (e.location().nativeId()) {
            case TypedValue.Null ignored -> node.putNull(NATIVE_ID);
            case TypedValue.Int(long number) -> node.put(NATIVE_ID, number);
            case TypedValue.Text(String text) -> node.put(NATIVE_ID, text);
        }
        node.put(SOURCE_LANGUAGE, e.content().sourceLanguage());
        node.put(TARGET_LANGUAGE, e.content().targetLanguage());
        node.put(PATH_KIND, e.content().pathKind().name());
        node.put(SOURCE_SCOPE, e.location().sourceScope());
        node.put(SOURCE_TEXT, e.content().sourceText());
        ArrayNode context = node.putArray(CONTEXT);
        e.content().context().forEach(context::add);
        node.put(TARGET_TEXT, e.content().targetText());
        node.put(UPSTREAM_TAG, e.upstreamTag());
        node.put(UPSTREAM_CLASS, e.upstreamClass().name());
        node.put(REUSE_SCOPE, e.reuseScope().toString());
        ObjectNode rights = node.putObject(RIGHTS);
        rights.put(EXTERNAL_PROCESSING, e.rights().externalProcessing().name());
        rights.put(CROSS_DATASET_REUSE, e.rights().crossDatasetReuse().name());
        rights.put(REDISTRIBUTION, e.rights().redistribution().name());
        ArrayNode assessments = node.putArray(ASSESSMENTS);
        for (BundleRecord.Assessment a : rec.assessments()) {
            ObjectNode assessment = assessments.addObject();
            assessment.put(RULE, a.rule());
            ArrayNode flags = assessment.putArray(FLAGS);
            (a.flags().isEmpty() ? EnumSet.noneOf(EvidenceFlag.class) : EnumSet.copyOf(a.flags()))
                    .forEach(f -> flags.add(f.name()));
        }
        ArrayNode decisions = node.putArray(DECISIONS);
        for (BundleRecord.Decision d : rec.decisions()) {
            ObjectNode decision = decisions.addObject();
            decision.put(KIND, d.kind().name());
            decision.put(REASON, d.reason());
            decision.put(DECIDED_AT, d.decidedAt());
        }
        return node;
    }

    static BundleRecord decode(JsonNode json, long line) {
        StrictObject node = new StrictObject(json, line, RECORD);
        String id = node.string(EVIDENCE_ID);
        Origin origin = node.enumValue(ORIGIN, Origin.class);
        if (!BundleRecord.QUALITY.equals(node.string(QUALITY))) {
            throw node.invalid("has an unknown quality state");
        }
        DatasetId dataset = node.parsed(DATASET_ID, DatasetId::new);
        String snapshotRef = node.string(SNAPSHOT_REF);
        SnapshotRef ref = node.parsed(SNAPSHOT_REF, SnapshotRef::parse);
        if (!ref.dataset().equals(dataset)) {
            throw node.invalid("has a snapshot reference of another dataset");
        }
        Evidence.Location location = new Evidence.Location(dataset, snapshotRef, node.string(ROW_KEY),
                node.typed(NATIVE_ID), node.string(SOURCE_SCOPE));
        Evidence.Content content = new Evidence.Content(node.string(SOURCE_LANGUAGE), node.string(TARGET_LANGUAGE),
                node.enumValue(PATH_KIND, PathKind.class), node.string(SOURCE_TEXT), node.strings(CONTEXT),
                node.string(TARGET_TEXT));
        String tag = node.nullableString(UPSTREAM_TAG);
        UpstreamClass upstreamClass = node.enumValue(UPSTREAM_CLASS, UpstreamClass.class);
        ReuseScope scope = node.parsed(REUSE_SCOPE, ReuseScope::parse);
        Evidence evidence = new Evidence(id, origin, location, content, tag, scope, rights(node.object(RIGHTS,
                RIGHTS_FIELDS)));
        if (!evidence.hasCanonicalId()) {
            throw node.invalid("has an evidence ID that does not match its content");
        }
        if (evidence.upstreamClass() != upstreamClass) {
            throw node.invalid("has an upstream class that does not match its tag");
        }
        return new BundleRecord(evidence, assessments(node), decisions(node));
    }

    private static Rights rights(StrictObject rights) {
        return new Rights(rights.enumValue(EXTERNAL_PROCESSING, RightsDecision.class),
                rights.enumValue(CROSS_DATASET_REUSE, RightsDecision.class),
                rights.enumValue(REDISTRIBUTION, RightsDecision.class));
    }

    private static List<BundleRecord.Assessment> assessments(StrictObject node) {
        List<BundleRecord.Assessment> assessments = new ArrayList<>();
        Set<String> rules = new java.util.HashSet<>();
        for (StrictObject a : node.objects(ASSESSMENTS, ASSESSMENT)) {
            String rule = a.string(RULE);
            if (!RULES.contains(rule)) {
                throw a.invalid("has an unknown evidence rule version");
            }
            if (!rules.add(rule)) {
                throw a.invalid("has two assessments of one rule version");
            }
            List<EvidenceFlag> flags = new ArrayList<>();
            for (String name : a.strings(FLAGS)) {
                EvidenceFlag flag = StrictObject.enumNamed(name, EvidenceFlag.class);
                if (flag == null || (!flags.isEmpty() && flags.getLast().compareTo(flag) >= 0)) {
                    throw a.invalid("has unknown, repeated or unsorted flags");
                }
                flags.add(flag);
            }
            assessments.add(new BundleRecord.Assessment(rule, Set.copyOf(flags)));
        }
        if (!rules.contains(EvidenceFlagger.VERSION)) {
            throw node.invalid("has no " + EvidenceFlagger.VERSION + " assessment");
        }
        return assessments;
    }

    private static List<BundleRecord.Decision> decisions(StrictObject node) {
        List<BundleRecord.Decision> decisions = new ArrayList<>();
        for (StrictObject d : node.objects(DECISIONS, DECISION)) {
            decisions.add(new BundleRecord.Decision(d.enumValue(KIND, DecisionKind.class), d.string(REASON),
                    d.string(DECIDED_AT)));
        }
        return decisions;
    }
}
