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

    /** Names of parameters whose values are always secret. */
    private static final String SECRET_NAMES =
            "api[_-]?key|auth[_-]?key|access[_-]?token|refresh[_-]?token|token|secret|password";

    /**
     * The body of a quoted value whose opening quote is capture group 2: everything up to the matching closing
     * quote on the same line, allowing backslash escapes, then the closing quote itself.
     */
    private static final String QUOTED_BODY = "(?:\\\\.|(?!\\2)[^\\\\\\r\\n])*\\2";

    /**
     * Each rule keeps capture group 1 (a harmless prefix such as a header or parameter name, plus any opening
     * quote), masks the rest of the match and then appends capture group 2 if the rule has one (the opening quote,
     * re-emitted as the closing quote). Order matters: quoted values are masked as a whole first, so a scheme, space, comma or semicolon
     * inside the quotes cannot end the masked span early; header rules run before the generic token rules.
     * Every rule is idempotent on its own output.
     */
    private static final List<Pattern> RULES = List.of(
            // Quoted values, double or single, of the authorization header or a secret parameter, including
            // JSON-style quoted names: Authorization: "Bearer xyz", {"password": "a b"}, token='x;y'
            Pattern.compile("(?i)(\\b(?:authorization|" + SECRET_NAMES + ")[\"']?\\s*[:=]\\s*([\"']))"
                    + QUOTED_BODY),
            // Authorization: Bearer xyz / Authorization: DeepL-Auth-Key xyz / Authorization=xyz / Bearer "xyz"
            Pattern.compile("(?i)(\\bauthorization[\"']?\\s*[:=]\\s*[\"']?"
                    + "(?:(?:bearer|basic|deepl-auth-key)\\s+[\"']?)?)[^\\s,;\"']+"),
            // Bearer xyz outside a header
            Pattern.compile("(?i)(\\bbearer\\s+[\"']?)[A-Za-z0-9._~+/=-]{4,}"),
            // DeepL-Auth-Key xyz outside a header
            Pattern.compile("(?i)(\\bdeepl-auth-key\\s+[\"']?)[^\\s,;\"']+"),
            // name=value or name: value for common secret parameter names, including an unterminated quote
            Pattern.compile("(?i)(\\b(?:" + SECRET_NAMES + ")[\"']?\\s*[=:]\\s*[\"']?)[^\\s&\",;']+"),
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
                result = matcher.replaceAll(match -> Matcher.quoteReplacement(
                        match.group(1) + MARKER + (match.groupCount() >= 2 ? match.group(2) : "")));
            }
        }
        return result;
    }
}
