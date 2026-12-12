package com.github.denrzv.repertorytranslator.domain.source.graph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.source.Field;
import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.RemedyLinkRecord;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import com.github.denrzv.repertorytranslator.domain.source.StructureKind;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class GraphValidatorTest {

    private static final String DAY = "Day";
    private static final String WEATHER = "Weather";
    private static final String RAIN = "Rain";

    /** A test row; {@code parent} null means root. */
    private record Row(String key, String id, String parent, Long level, Long chapter, String text) {
    }

    private static Row row(String key, String id, String parent) {
        return new Row(key, id, parent, null, null, key);
    }

    private static Row leveled(String key, String id, String parent, long level, long chapter) {
        return new Row(key, id, parent, level, chapter, key);
    }

    private static NativeId nid(String id) {
        return new NativeId(TypedValue.ofText(id));
    }

    private static NativeIdIndex index(List<Row> rows) {
        NativeIdIndex index = new NativeIdIndex();
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            index.add(new GraphNode(new RowKey(r.key()), i + 1L, nid(r.id()), r.parent() == null ? null : nid(r.parent()),
                    TypedValue.of(r.chapter()), r.level(), r.text()));
        }
        return index;
    }

    private static ValidationResult validate(List<Row> rows) {
        return validate(rows, Set.of());
    }

    private static ValidationResult validate(List<Row> rows, Set<String> foreign) {
        Set<NativeId> foreignIds = new HashSet<>();
        foreign.forEach(id -> foreignIds.add(nid(id)));
        return new GraphValidator().validate(index(rows), foreignIds, StructureKind.EXPLICIT_PARENT);
    }

    private static Map<String, RubricPath> paths(ValidationResult result) {
        Map<String, RubricPath> paths = new HashMap<>();
        for (int i = 0; i < result.size(); i++) {
            RubricPath path = result.pathAt(i);
            paths.put(path.rowKey().value(), path);
        }
        return paths;
    }

    private static List<String> keys(List<RowKey> rowKeys) {
        return rowKeys.stream().map(RowKey::value).toList();
    }

    @Test
    void anomaliesKeepEveryRow() {
        ValidationResult result = validate(List.of(row("a", "1", null), row("b", "2", "99")));

        assertThat(result.size()).isEqualTo(2);
        assertThat(result.anomalies()).extracting(Anomaly::type).containsExactly(AnomalyType.MISSING_PARENT);
    }

    @Test
    void duplicateRowKeyIsHardError() {
        List<Row> rows = List.of(row("b", "1", null), row("x", "2", null), row("b", "3", null));

        assertThatThrownBy(() -> index(rows)).isInstanceOf(SourceRejectedException.class)
                .hasMessageContaining("duplicate row key b").hasMessageContaining("1").hasMessageContaining("3");
    }

    @Test
    void parentOnlyInAnotherDatasetIsOutOfScope() {
        Map<String, RubricPath> paths = paths(validate(List.of(row("a", "1", "b-root")), Set.of("b-root")));

        RubricPath path = paths.get("a");
        assertThat(path.kind()).isEqualTo(PathKind.UNRESOLVED);
        assertThat(path.unresolvedReason()).isEqualTo(AnomalyType.PARENT_OUT_OF_SCOPE);
        assertThat(path.lineage().parentRowKey()).isNull();
    }

    @Test
    void parentIdSharedByTwoRowsIsAmbiguous() {
        ValidationResult result = validate(List.of(row("p1", "7", null), row("p2", "7", null), row("c", "8", "7")));

        Anomaly ambiguous = result.anomalies().stream().filter(a -> a.type() == AnomalyType.AMBIGUOUS_PARENT)
                .findFirst().orElseThrow();
        assertThat(keys(ambiguous.rowKeys())).containsExactly("c", "p1", "p2");
        RubricPath child = paths(result).get("c");
        assertThat(child.kind()).isEqualTo(PathKind.UNRESOLVED);
        assertThat(child.lineage().parentRowKey()).isNull();
        assertThat(result.size()).isEqualTo(3);
    }

    @Test
    void twoNodeCycleIsHardError() {
        List<Row> rows = List.of(row("x", "1", "2"), row("y", "2", "1"));

        assertThatThrownBy(() -> validate(rows)).isInstanceOf(SourceRejectedException.class)
                .hasMessageContaining("cycle").hasMessageContaining("x").hasMessageContaining("y");
    }

    @Test
    void selfParentIsCycle() {
        assertThatThrownBy(() -> validate(List.of(row("a", "1", null), row("s", "5", "5"))))
                .isInstanceOf(SourceRejectedException.class).hasMessageContaining("cycle").hasMessageContaining("s");
    }

    private static List<Row> chain(int length) {
        List<Row> rows = new ArrayList<>(length);
        for (int i = 0; i < length; i++) {
            rows.add(row("k" + i, Integer.toString(i), i == 0 ? null : Integer.toString(i - 1)));
        }
        return rows;
    }

    @Test
    void chainDeeperThanLimitIsRejectedWithoutStackOverflow() {
        List<Row> rows = chain(10_000);

        assertThatThrownBy(() -> validate(rows)).isInstanceOf(SourceRejectedException.class)
                .hasMessageContaining("DEPTH_LIMIT_EXCEEDED").hasMessageContaining("k256");
    }

    @Test
    void chainOf256RowsIsAccepted() {
        Map<String, RubricPath> paths = paths(validate(chain(256)));

        RubricPath last = paths.get("k255");
        assertThat(last.kind()).isEqualTo(PathKind.RESOLVED);
        assertThat(last.lineage().depth()).isEqualTo(255);
        assertThat(last.lineage().ancestors()).hasSize(255);
    }

    @Test
    void childrenBeforeParentsResolveLikeRootFirst() {
        List<Row> childFirst = List.of(row(RAIN, "2", "1"), row(WEATHER, "1", "0"), row(DAY, "0", null));
        List<Row> rootFirst = List.of(row(DAY, "0", null), row(WEATHER, "1", "0"), row(RAIN, "2", "1"));

        RubricPath rain = paths(validate(childFirst)).get(RAIN);
        assertThat(rain.kind()).isEqualTo(PathKind.RESOLVED);
        assertThat(rain.lineage().depth()).isEqualTo(2);
        assertThat(keys(rain.lineage().ancestors())).containsExactly(DAY, WEATHER);
        assertThat(rain).isEqualTo(paths(validate(rootFirst)).get(RAIN));
    }

    @Test
    void levelMismatchQuarantinesSubtreeButKeepsPath() {
        Map<String, RubricPath> paths = paths(validate(List.of(
                leveled("root", "1", null, 1, 2), leveled("child", "2", "1", 3, 2), leveled("grand", "3", "2", 4, 2))));

        assertThat(paths.get("root").quarantine().eligibility()).isEqualTo(Eligibility.ELIGIBLE);
        assertThat(paths.get("child").quarantine().reasons()).containsExactly(QuarantineReason.LEVEL_MISMATCH);
        assertThat(paths.get("child").kind()).isEqualTo(PathKind.RESOLVED);
        assertThat(paths.get("child").lineage().depth()).isEqualTo(1);
        assertThat(paths.get("grand").quarantine().reasons()).containsExactly(QuarantineReason.ANCESTOR_QUARANTINED);
        assertThat(paths.get("grand").kind()).isEqualTo(PathKind.RESOLVED);
    }

    @Test
    void chapterBoundaryCrossedIsQuarantined() {
        ValidationResult result = validate(List.of(leveled("root", "1", null, 1, 2), leveled("child", "2", "1", 2, 3)));

        assertThat(result.anomalies()).extracting(Anomaly::type).containsExactly(AnomalyType.CHAPTER_MISMATCH);
        assertThat(paths(result).get("child").quarantine().reasons()).containsExactly(QuarantineReason.CHAPTER_MISMATCH);
    }

    @Test
    void duplicateNativeIdLeavesKeepOwnPathsAndAreQuarantined() {
        ValidationResult result = validate(List.of(
                row("p1", "1", null), row("p2", "2", null), row("l1", "42", "1"), row("l2", "42", "2")));

        List<Anomaly> duplicates = result.anomalies().stream()
                .filter(a -> a.type() == AnomalyType.DUPLICATE_NATIVE_ID).toList();
        assertThat(duplicates).hasSize(1);
        assertThat(keys(duplicates.getFirst().rowKeys())).containsExactly("l1", "l2");
        Map<String, RubricPath> paths = paths(result);
        for (String leaf : List.of("l1", "l2")) {
            assertThat(paths.get(leaf).kind()).isEqualTo(PathKind.RESOLVED);
            assertThat(paths.get(leaf).quarantine().reasons()).containsExactly(QuarantineReason.DUPLICATE_NATIVE_ID);
        }
        assertThat(paths.get("l1").lineage().parentRowKey()).isEqualTo(new RowKey("p1"));
        assertThat(paths.get("l2").lineage().parentRowKey()).isEqualTo(new RowKey("p2"));
        assertThat(result.quarantinedRows()).isEqualTo(2);
    }

    @Test
    void pathBelowMissingGrandparentIsUnresolved() {
        Map<String, RubricPath> paths = paths(validate(List.of(
                row("parent", "2", "1"), row("child", "3", "2"))));

        RubricPath child = paths.get("child");
        assertThat(child.kind()).isEqualTo(PathKind.UNRESOLVED);
        assertThat(child.unresolvedReason()).isEqualTo(AnomalyType.MISSING_PARENT);
        assertThat(child.pathDigest()).isNull();
        assertThat(child.lineage().parentRowKey()).isEqualTo(new RowKey("parent"));
        assertThat(child.quarantine().reasons()).containsExactly(QuarantineReason.ANCESTOR_QUARANTINED);
    }

    @Test
    void resolvedPathDigestIsStable() {
        List<Row> rows = List.of(row(DAY, "0", null), row(WEATHER, "1", "0"), row(RAIN, "2", "1"));

        String digest = paths(validate(rows)).get(RAIN).pathDigest();
        assertThat(digest).hasSize(64).isEqualTo(paths(validate(rows)).get(RAIN).pathDigest());
    }

    private static List<Row> mixedRows() {
        return List.of(
                leveled("r1", "1", null, 1, 2), leveled("r2", "2", "1", 2, 2), leveled("r3", "3", "2", 4, 2),
                leveled("r4", "4", "3", 5, 2), leveled("r5", "5", "1", 2, 3), leveled("d1", "9", "2", 3, 2),
                leveled("d2", "9", "5", 3, 3), leveled("amb", "10", "9", 4, 2), leveled("miss", "11", "77", 2, 2),
                leveled("below", "12", "11", 3, 2), leveled("r6", "6", null, 1, 4));
    }

    private record Snapshot(PathKind kind, Integer depth, List<RowKey> ancestors, String digest,
            AnomalyType reason, Quarantine quarantine) {
    }

    private static Map<String, Snapshot> snapshot(ValidationResult result) {
        Map<String, Snapshot> out = new HashMap<>();
        paths(result).forEach((key, p) -> out.put(key, new Snapshot(p.kind(), p.lineage().depth(),
                p.lineage().ancestors(), p.pathDigest(), p.unresolvedReason(), p.quarantine())));
        return out;
    }

    private static Map<String, Set<String>> anomalyTypesByRow(ValidationResult result) {
        Map<String, Set<String>> out = new HashMap<>();
        for (Anomaly anomaly : result.anomalies()) {
            for (RowKey key : anomaly.rowKeys()) {
                out.computeIfAbsent(key.value(), k -> new TreeSet<>()).add(anomaly.type().name());
            }
        }
        return out;
    }

    @Test
    void shuffledSourceOrderGivesIdenticalResultsPerRowKey() {
        ValidationResult reference = validate(mixedRows());
        Map<String, Snapshot> expected = snapshot(reference);
        Map<String, Set<String>> expectedAnomalies = anomalyTypesByRow(reference);
        Random random = new Random(20261212L);
        for (int round = 0; round < 25; round++) {
            List<Row> shuffled = new ArrayList<>(mixedRows());
            Collections.shuffle(shuffled, random);

            ValidationResult result = validate(shuffled);

            assertThat(snapshot(result)).as("round %d", round).isEqualTo(expected);
            assertThat(anomalyTypesByRow(result)).as("round %d", round).isEqualTo(expectedAnomalies);
        }
    }

    @Test
    void anomalyOrderIsDeterministic() {
        List<Anomaly> first = validate(mixedRows()).anomalies();

        assertThat(validate(mixedRows()).anomalies()).isEqualTo(first);
        assertThat(first).extracting(Anomaly::sourcePosition).isSorted();
    }

    @Test
    void flatRowsGetFlatPaths() {
        NativeIdIndex index = index(List.of(row("d", "0", null), row("e", "1", null)));

        ValidationResult result = new GraphValidator().validate(index, Set.of(), StructureKind.FLAT_PATH);

        assertThat(paths(result).values()).allSatisfy(p -> {
            assertThat(p.kind()).isEqualTo(PathKind.FLAT);
            assertThat(p.pathDigest()).isNull();
        });
    }

    private static RemedyLinkRecord link(long position, String rubricId, long grade) {
        return new RemedyLinkRecord(position, nid(rubricId), TypedValue.of(1L), TypedValue.of(grade),
                TypedValue.of(1L), TypedValue.of(0L), List.<Field>of());
    }

    @Test
    void linksResolveThroughIndex() {
        NativeIdIndex index = index(List.of(row("a", "1", null), row("b", "42", null), row("c", "42", null)));
        LinkResolver resolver = new LinkResolver(index);

        LinkResolution ok = resolver.resolve(link(1, "1", 2));
        LinkResolution grade5 = resolver.resolve(link(2, "1", 5));
        LinkResolution ambiguous = resolver.resolve(link(3, "42", 3));
        LinkResolution missing = resolver.resolve(link(4, "404", 3));

        assertThat(ok.status()).isEqualTo(LinkResolution.Status.RESOLVED);
        assertThat(ok.quarantine()).isEqualTo(Quarantine.NONE);
        assertThat(grade5.status()).isEqualTo(LinkResolution.Status.RESOLVED);
        assertThat(grade5.resolvedRowKey()).isEqualTo(new RowKey("a"));
        assertThat(grade5.quarantine().reasons()).containsExactly(QuarantineReason.GRADE_OUT_OF_RANGE);
        assertThat(ambiguous.status()).isEqualTo(LinkResolution.Status.AMBIGUOUS);
        assertThat(ambiguous.resolvedRowKey()).isNull();
        assertThat(keys(ambiguous.anomalies().getFirst().rowKeys())).containsExactly("b", "c");
        assertThat(missing.quarantine().reasons()).containsExactly(QuarantineReason.MISSING_REFERENCE);
        assertThat(paths(new GraphValidator().validate(index, Set.of(), StructureKind.EXPLICIT_PARENT)).get("a")
                .quarantine()).as("a link's quarantine never changes its rubric").isEqualTo(Quarantine.NONE);
    }
}
