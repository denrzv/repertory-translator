package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What is translated (rule {@code tu-id-v1}): the language pair, the strategy, the verbatim ancestor texts (root to
 * parent, {@code TREE_LABEL} only) and the verbatim source text. Glossary entries and hints are deliberately
 * excluded; see {@link EffectiveInput}.
 */
public record TranslationUnit(String unitId, String sourceLanguage, String targetLanguage, Strategy strategy,
        List<String> context, String sourceText) {

    public static final String VERSION = "tu-id-v1";

    public TranslationUnit {
        Objects.requireNonNull(unitId, "unitId");
        Objects.requireNonNull(strategy, "strategy");
        Objects.requireNonNull(sourceText, "sourceText");
        context = List.copyOf(context);
        if (strategy == Strategy.FLAT_PATH && !context.isEmpty()) {
            throw new IllegalArgumentException("a flat-path unit has no ancestor context");
        }
    }

    /** Creates a unit and derives its ID. */
    public static TranslationUnit of(String sourceLanguage, String targetLanguage, Strategy strategy,
            List<String> context, String sourceText) {
        List<String> ctx = strategy == Strategy.TREE_LABEL ? context : List.of();
        return new TranslationUnit(id(sourceLanguage, targetLanguage, strategy, ctx, sourceText), sourceLanguage,
                targetLanguage, strategy, ctx, sourceText);
    }

    /** The {@code tu-id-v1} identity. */
    public static String id(String sourceLanguage, String targetLanguage, Strategy strategy, List<String> context,
            String sourceText) {
        List<String> values = new ArrayList<>(context.size() + 5);
        values.add(VERSION);
        values.add(sourceLanguage);
        values.add(targetLanguage);
        values.add(strategy.name());
        values.addAll(context);
        values.add(sourceText);
        return CanonicalEncoder.sha256().textList(values).hexDigest();
    }

    public long sourceCodePoints() {
        return Text.codePoints(sourceText);
    }

    public long contextCodePoints() {
        return context.stream().mapToLong(Text::codePoints).sum();
    }
}
