package com.github.denrzv.repertorytranslator.bootstrap.logging;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masks credential-like values in diagnostic text. This is defense in depth: code must still never log or
 * print credentials. The same rules protect log output and every other stderr diagnostic.
 */
public final class Redactor {

    /** Marker that replaces a masked value. */
    public static final String MARKER = "[REDACTED]";

    /**
     * Each rule keeps capture group 1 (a harmless prefix such as a header or parameter name) and masks the
     * rest of the match. Order matters: header rules run before the generic token rules.
     */
    private static final List<Pattern> RULES = List.of(
            // Authorization: Bearer xyz / Authorization: DeepL-Auth-Key xyz / Authorization=xyz
            Pattern.compile("(?i)(authorization\\s*[:=]\\s*(?:(?:bearer|basic|deepl-auth-key)\\s+)?)[^\\s,;]+"),
            // Bearer xyz outside a header
            Pattern.compile("(?i)(\\bbearer\\s+)[A-Za-z0-9._~+/=-]{4,}"),
            // DeepL-Auth-Key xyz outside a header
            Pattern.compile("(?i)(\\bdeepl-auth-key\\s+)[^\\s,;]+"),
            // name=value or name: value for common secret parameter names
            Pattern.compile("(?i)(\\b(?:api[_-]?key|auth[_-]?key|access[_-]?token|refresh[_-]?token|token|secret|password)"
                    + "\\s*[=:]\\s*\"?)[^\\s&\",;']+"),
            // OpenAI-style keys: sk-..., sk-proj-...
            Pattern.compile("()\\bsk-[A-Za-z0-9_-]{16,}"),
            // DeepL free-tier keys: <uuid>:fx
            Pattern.compile("()\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}:fx\\b"));

    private Redactor() {
    }

    /** Returns {@code text} with every credential-like value replaced by {@link #MARKER}. */
    public static String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = text;
        for (Pattern rule : RULES) {
            Matcher matcher = rule.matcher(result);
            if (matcher.find()) {
                result = matcher.replaceAll(match -> Matcher.quoteReplacement(match.group(1) + MARKER));
            }
        }
        return result;
    }
}
