package com.github.denrzv.repertorytranslator.domain.source;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The public snapshot reference {@code <dataset>:<adapter>:<adapter-version>:<sha256>}. It always carries the
 * full 64-digit input digest, so it is a function of the snapshot identity and cannot collide.
 */
public record SnapshotRef(DatasetId dataset, String adapterId, int adapterVersion, String inputSha256) {

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern ADAPTER = Pattern.compile("[a-z][a-z0-9-]*");
    private static final Pattern REFERENCE = Pattern.compile("([^:]+):([^:]+):([0-9]{1,9}):([^:]+)");

    public SnapshotRef {
        Objects.requireNonNull(dataset, "dataset");
        if (adapterId == null || !ADAPTER.matcher(adapterId).matches()) {
            throw new IllegalArgumentException("invalid adapter ID");
        }
        if (adapterVersion < 1) {
            throw new IllegalArgumentException("invalid adapter version");
        }
        if (inputSha256 == null || !SHA256.matcher(inputSha256).matches()) {
            throw new IllegalArgumentException("a snapshot reference needs the full 64-digit SHA-256 digest");
        }
    }

    /** Parses a full reference. Abbreviated digests are rejected. */
    public static SnapshotRef parse(String text) {
        Matcher matcher = REFERENCE.matcher(text == null ? "" : text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("invalid snapshot reference");
        }
        return new SnapshotRef(new DatasetId(matcher.group(1)), matcher.group(2),
                Integer.parseInt(matcher.group(3)), matcher.group(4));
    }

    @Override
    public String toString() {
        return dataset + ":" + adapterId + ":" + adapterVersion + ":" + inputSha256;
    }
}
