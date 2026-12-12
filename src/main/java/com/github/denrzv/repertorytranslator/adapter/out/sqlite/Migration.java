package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One bundled migration script {@code db/migration/V<NNN>__<name>.sql} with its SHA-256 checksum. */
record Migration(int version, String name, String sql, String sha256) {

    static final String INDEX = "/db/migration/index.txt";
    private static final Pattern FILE = Pattern.compile("V(\\d{3})__([a-z0-9_]+)\\.sql");

    /** Loads the bundled migrations listed in the index, in ascending version order. */
    static List<Migration> bundled() {
        List<Migration> migrations = new ArrayList<>();
        for (String line : resource(INDEX).split("\n")) {
            String file = line.strip();
            if (file.isEmpty()) {
                continue;
            }
            Matcher matcher = FILE.matcher(file);
            if (!matcher.matches()) {
                throw new IllegalStateException("invalid migration file name in index: " + file);
            }
            String sql = resource("/db/migration/" + file);
            int version = Integer.parseInt(matcher.group(1));
            if (!migrations.isEmpty() && migrations.getLast().version() >= version) {
                throw new IllegalStateException("migration index is not in ascending order");
            }
            migrations.add(new Migration(version, matcher.group(2), sql, sha256(sql)));
        }
        return List.copyOf(migrations);
    }

    /** Splits the script into statements on semicolons at line ends; scripts contain no other semicolons. */
    List<String> statements() {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : sql.split("\n")) {
            String trimmed = line.strip();
            if (trimmed.startsWith("--")) {
                continue;
            }
            current.append(line).append('\n');
            if (trimmed.endsWith(";")) {
                statements.add(current.toString().strip());
                current.setLength(0);
            }
        }
        if (!current.toString().isBlank()) {
            statements.add(current.toString().strip());
        }
        return statements;
    }

    private static String resource(String name) {
        try (InputStream in = Migration.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IllegalStateException("missing bundled resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
