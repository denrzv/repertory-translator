package com.github.denrzv.repertorytranslator.domain.source.graph;

import com.github.denrzv.repertorytranslator.domain.source.Field;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * The {@code canon-v1} typed byte encoding (design D7). Every value is a type tag followed by its payload, so
 * value and record boundaries are unambiguous and an integer never encodes like text with the same digits.
 */
public final class CanonicalEncoder {

    /** The encoding version stored with each content digest. */
    public static final String VERSION = "canon-v1";

    static final int TAG_NULL = 0x00;
    static final int TAG_INTEGER = 0x01;
    static final int TAG_TEXT = 0x02;
    static final int TAG_BLOB = 0x03;
    static final int TAG_LIST = 0x04;
    static final int TAG_RECORD = 0x10;
    static final int END = 0xFF;

    private final OutputStream out;
    private final MessageDigest digest;

    private CanonicalEncoder(OutputStream out, MessageDigest digest) {
        this.out = out;
        this.digest = digest;
    }

    /** Returns an encoder that writes the encoded bytes to {@code out}. */
    public static CanonicalEncoder to(OutputStream out) {
        return new CanonicalEncoder(out, null);
    }

    /** Returns an encoder that only feeds a SHA-256 digest; finish it with {@link #hexDigest()}. */
    public static CanonicalEncoder sha256() {
        MessageDigest digest = newSha256();
        return new CanonicalEncoder(new DigestOutputStream(OutputStream.nullOutputStream(), digest), digest);
    }

    /** Returns a new SHA-256 message digest. */
    public static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /** Returns the lowercase hexadecimal form of {@code bytes}. */
    public static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }

    /** Returns the digest of everything written so far, in lowercase hex. Only for {@link #sha256()} encoders. */
    public String hexDigest() {
        if (digest == null) {
            throw new IllegalStateException("not a digest encoder");
        }
        return hex(digest.digest());
    }

    public CanonicalEncoder nullValue() {
        return write(TAG_NULL);
    }

    public CanonicalEncoder integer(long value) {
        write(TAG_INTEGER);
        for (int shift = 56; shift >= 0; shift -= 8) {
            write((int) (value >>> shift) & 0xFF);
        }
        return this;
    }

    /** Writes TEXT, or NULL when {@code value} is null. The UTF-8 bytes are written unnormalized. */
    public CanonicalEncoder text(String value) {
        if (value == null) {
            return nullValue();
        }
        return bytes(TAG_TEXT, value.getBytes(StandardCharsets.UTF_8));
    }

    /** Writes INTEGER, or NULL when {@code value} is null. */
    public CanonicalEncoder integer(Long value) {
        return value == null ? nullValue() : integer(value.longValue());
    }

    public CanonicalEncoder blob(byte[] value) {
        return bytes(TAG_BLOB, value);
    }

    /** Starts a LIST of {@code count} elements; the caller then writes each element as a value. */
    public CanonicalEncoder list(int count) {
        write(TAG_LIST);
        return int32(count);
    }

    /** Writes a LIST of TEXT values. */
    public CanonicalEncoder textList(List<String> values) {
        list(values.size());
        values.forEach(this::text);
        return this;
    }

    /** Starts a record of {@code fieldCount} fields; the caller then writes each field as a value. */
    public CanonicalEncoder record(String section, int fieldCount) {
        write(TAG_RECORD);
        text(section);
        return int32(fieldCount);
    }

    /** Writes a typed source value. */
    public CanonicalEncoder value(TypedValue value) {
        return switch (value) {
            case TypedValue.Null ignored -> nullValue();
            case TypedValue.Int(long number) -> integer(number);
            case TypedValue.Text(String text) -> text(text);
        };
    }

    /** Writes the values of {@code fields} in their given order. */
    public CanonicalEncoder values(List<Field> fields) {
        fields.forEach(field -> value(field.value()));
        return this;
    }

    /** Writes the end marker {@code 0xFF}. */
    public CanonicalEncoder end() {
        return write(END);
    }

    private CanonicalEncoder bytes(int tag, byte[] payload) {
        write(tag);
        int32(payload.length);
        try {
            out.write(payload);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return this;
    }

    private CanonicalEncoder int32(int value) {
        for (int shift = 24; shift >= 0; shift -= 8) {
            write((value >>> shift) & 0xFF);
        }
        return this;
    }

    private CanonicalEncoder write(int b) {
        try {
            out.write(b);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return this;
    }
}
