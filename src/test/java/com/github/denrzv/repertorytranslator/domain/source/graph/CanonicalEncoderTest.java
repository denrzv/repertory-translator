package com.github.denrzv.repertorytranslator.domain.source.graph;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.io.ByteArrayOutputStream;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class CanonicalEncoderTest {

    private static String hex(Consumer<CanonicalEncoder> writer) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writer.accept(CanonicalEncoder.to(out));
        return HexFormat.of().formatHex(out.toByteArray());
    }

    @Test
    void nullTag() {
        assertThat(hex(CanonicalEncoder::nullValue)).isEqualTo("00");
    }

    @Test
    void integerTagIsBigEndianTwosComplement() {
        assertThat(hex(e -> e.integer(1L))).isEqualTo("01" + "0000000000000001");
        assertThat(hex(e -> e.integer(-1L))).isEqualTo("01" + "ffffffffffffffff");
        assertThat(hex(e -> e.integer(Long.MIN_VALUE))).isEqualTo("01" + "8000000000000000");
    }

    @Test
    void textTagIsLengthPrefixedUtf8() {
        assertThat(hex(e -> e.text(""))).isEqualTo("02" + "00000000");
        assertThat(hex(e -> e.text("𝔄"))).isEqualTo("02" + "00000004" + "f09d9484");
        assertThat(hex(e -> e.text("Café"))).as("unnormalized").isEqualTo("02" + "00000006" + "43616665cc81");
    }

    @Test
    void blobTag() {
        assertThat(hex(e -> e.blob(new byte[] {1, 2}))).isEqualTo("03" + "00000002" + "0102");
    }

    @Test
    void listTag() {
        assertThat(hex(e -> e.list(2).nullValue().integer(1L)))
                .isEqualTo("04" + "00000002" + "00" + "01" + "0000000000000001");
    }

    @Test
    void recordTag() {
        assertThat(hex(e -> e.record("s", 1).nullValue()))
                .isEqualTo("10" + "02" + "00000001" + "73" + "00000001" + "00");
    }

    @Test
    void endMarker() {
        assertThat(hex(CanonicalEncoder::end)).isEqualTo("ff");
    }

    @Test
    void boundariesAreUnambiguous() {
        assertThat(hex(e -> e.textList(List.of("a", "bc")))).isNotEqualTo(hex(e -> e.textList(List.of("ab", "c"))));
        assertThat(hex(e -> e.text(null))).isNotEqualTo(hex(e -> e.text("")));
        assertThat(hex(e -> e.value(TypedValue.of(1L)))).isNotEqualTo(hex(e -> e.value(TypedValue.ofText("1"))));
    }

    @Test
    void pathDigestIsStableAndTypeSensitive() {
        List<PathDigest.Step> path = List.of(
                new PathDigest.Step(new NativeId(TypedValue.of(1L)), "Day"),
                new PathDigest.Step(new NativeId(TypedValue.of(2L)), "Weather"));
        List<PathDigest.Step> textIds = List.of(
                new PathDigest.Step(new NativeId(TypedValue.ofText("1")), "Day"),
                new PathDigest.Step(new NativeId(TypedValue.ofText("2")), "Weather"));

        assertThat(PathDigest.of(path)).isEqualTo(PathDigest.of(List.copyOf(path))).hasSize(64);
        assertThat(PathDigest.of(path)).isNotEqualTo(PathDigest.of(textIds));
        assertThat(PathDigest.of(path)).isNotEqualTo(PathDigest.of(path.subList(0, 1)));
    }
}
