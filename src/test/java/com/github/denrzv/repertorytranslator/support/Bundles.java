package com.github.denrzv.repertorytranslator.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.UnaryOperator;

/** Edits bundle lines in tests and reseals the trailer, as a careful forger would. */
public final class Bundles {

    private Bundles() {
    }

    /** The lines without the trailer. */
    public static List<String> body(Path bundle) throws IOException {
        List<String> lines = new ArrayList<>(Files.readAllLines(bundle, StandardCharsets.UTF_8));
        lines.removeLast();
        return lines;
    }

    /** Writes the lines with a recomputed trailer. */
    public static Path reseal(Path target, List<String> body) throws IOException {
        StringBuilder text = new StringBuilder();
        body.forEach(line -> text.append(line).append('\n'));
        String sha = sha256(text.toString().getBytes(StandardCharsets.UTF_8));
        text.append("{\"records\":").append(body.size() - 1).append(",\"sha256\":\"").append(sha).append("\"}\n");
        return Files.writeString(target, text.toString(), StandardCharsets.UTF_8);
    }

    /** Copies a bundle, applying {@code edit} to line {@code index} (0 is the header), and reseals it. */
    public static Path edited(Path bundle, Path target, int index, UnaryOperator<String> edit) throws IOException {
        List<String> body = body(bundle);
        body.set(index, edit.apply(body.get(index)));
        return reseal(target, body);
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
