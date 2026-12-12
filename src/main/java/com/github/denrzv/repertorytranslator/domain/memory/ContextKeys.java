package com.github.denrzv.repertorytranslator.domain.memory;

import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import com.github.denrzv.repertorytranslator.domain.source.graph.PathKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The context keys of one row (design D2). Each key is the SHA-256 of the {@code canon-v1} encoding of a LIST of
 * TEXT values {@code ["tm-key-v1", kind, sourceLanguage, ...]} over normalized source texts; a missing parent is
 * encoded as NULL. Keys never include native IDs or row keys.
 */
public record ContextKeys(Map<KeyKind, String> keys) {

    /** Structure marker of explicit-tree exact paths. */
    public static final String TREE = "TREE";
    /** Structure marker of flat-path exact paths. */
    public static final String FLAT = "FLAT";

    public ContextKeys {
        Map<KeyKind, String> copy = new EnumMap<>(KeyKind.class);
        copy.putAll(keys);
        keys = Collections.unmodifiableMap(copy);
    }

    /**
     * Derives the keys of a row.
     *
     * @param ancestors the verbatim source texts from the root to the parent, for a {@code RESOLVED} row
     */
    public static ContextKeys of(String sourceLanguage, PathKind kind, List<String> ancestors, String text) {
        Objects.requireNonNull(sourceLanguage, "sourceLanguage");
        Map<KeyKind, String> keys = new EnumMap<>(KeyKind.class);
        String self = MatchText.normalize(text);
        keys.put(KeyKind.TEXT, hash(KeyKind.TEXT, sourceLanguage, List.of(self)));
        if (kind == PathKind.FLAT) {
            keys.put(KeyKind.EXACT_PATH, hash(KeyKind.EXACT_PATH, sourceLanguage, List.of(FLAT, self)));
        } else if (kind == PathKind.RESOLVED) {
            List<String> path = new ArrayList<>(ancestors.size() + 2);
            path.add(TREE);
            ancestors.forEach(a -> path.add(MatchText.normalize(a)));
            path.add(self);
            String root = ancestors.isEmpty() ? self : MatchText.normalize(ancestors.getFirst());
            String parent = ancestors.isEmpty() ? null : MatchText.normalize(ancestors.getLast());
            keys.put(KeyKind.EXACT_PATH, hash(KeyKind.EXACT_PATH, sourceLanguage, path));
            keys.put(KeyKind.CHAPTER_PARENT, hash(KeyKind.CHAPTER_PARENT, sourceLanguage,
                    Arrays.asList(root, parent, self)));
            keys.put(KeyKind.PARENT, hash(KeyKind.PARENT, sourceLanguage, Arrays.asList(parent, self)));
        }
        return new ContextKeys(keys);
    }

    /** Returns the key of {@code kind}, if the row has one. */
    public Optional<String> get(KeyKind kind) {
        return Optional.ofNullable(keys.get(kind));
    }

    private static String hash(KeyKind kind, String sourceLanguage, List<String> texts) {
        List<String> values = new ArrayList<>(texts.size() + 3);
        values.add(MatchText.VERSION);
        values.add(kind.name());
        values.add(sourceLanguage);
        values.addAll(texts);
        return CanonicalEncoder.sha256().textList(values).hexDigest();
    }
}
