package com.github.denrzv.repertorytranslator.domain.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class SourceValuesTest {

    private static final String DIGEST = "0123456789abcdef".repeat(4);

    @ParameterizedTest
    @ValueSource(strings = {"demo", "synthetic-tree", "a", "0kent-11"})
    void acceptsValidDatasetIds(String id) {
        assertThat(new DatasetId(id).value()).isEqualTo(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Bad ID", "-demo", "Demo", "demo_1", "a:b"})
    void rejectsInvalidDatasetIds(String id) {
        assertThatThrownBy(() -> new DatasetId(id)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid dataset ID");
    }

    @Test
    void rejectsDatasetIdLongerThan63() {
        assertThat(new DatasetId("a".repeat(63)).value()).hasSize(63);
        assertThatThrownBy(() -> new DatasetId("a".repeat(64))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void snapshotReferenceCarriesFullDigestAndRoundTrips() {
        SnapshotRef ref = new SnapshotRef(new DatasetId("demo"), "jsonl", 1, DIGEST);

        assertThat(ref).hasToString("demo:jsonl:1:" + DIGEST);
        assertThat(SnapshotRef.parse(ref.toString())).isEqualTo(ref);
    }

    @Test
    void abbreviatedSnapshotReferenceIsRejected() {
        assertThatThrownBy(() -> SnapshotRef.parse("demo:jsonl:1:" + DIGEST.substring(0, 16)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("full 64-digit");
    }

    @Test
    void rightsDefaultToUnknownAndNotPermitted() {
        Rights rights = Rights.parse(List.of());

        assertThat(rights).isEqualTo(Rights.DEFAULT);
        for (Rights.Kind kind : Rights.Kind.values()) {
            assertThat(rights.decision(kind)).isEqualTo(RightsDecision.UNKNOWN);
            assertThat(rights.decision(kind).permitted()).isFalse();
        }
    }

    @Test
    void oneDecisionGrantedOthersStayUnknown() {
        Rights rights = Rights.parse(List.of("external-processing=permitted"));

        assertThat(rights.externalProcessing()).isEqualTo(RightsDecision.PERMITTED);
        assertThat(rights.crossDatasetReuse()).isEqualTo(RightsDecision.UNKNOWN);
        assertThat(rights.redistribution()).isEqualTo(RightsDecision.UNKNOWN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"resale=yes", "redistribution=yes", "redistribution", "external-processing=PERMITTED"})
    void malformedRightsAreRejected(String option) {
        assertThatThrownBy(() -> Rights.parse(List.of(option))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void repeatedRightsDecisionIsRejected() {
        assertThatThrownBy(() -> Rights.parse(List.of("redistribution=denied", "redistribution=permitted")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("twice");
    }

    @Test
    void typedValuesKeepStorageClass() {
        assertThat(TypedValue.of(1L)).isNotEqualTo(TypedValue.ofText("1"));
        assertThat(TypedValue.of(null)).isSameAs(TypedValue.NULL);
        assertThat(NativeId.ofNullable(TypedValue.NULL)).isNull();
    }
}
