package com.github.denrzv.repertorytranslator.domain.provider;

import com.github.denrzv.repertorytranslator.domain.source.graph.CanonicalEncoder;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * One provider request built from a stored plan (rule {@code rq-id-v1}): its deterministic ID, the provider, its
 * ordinal in the build, the language pair, the items in key order and, for DeepL, the glossary entry set it
 * applies (null when none applies). The key-to-effective-input mapping is recorded before dispatch.
 */
public record ProviderRequest(String requestId, ProviderName provider, int ordinal, String sourceLanguage,
        String targetLanguage, List<RequestItem> items, GlossaryEntrySet glossarySet) {

    public static final String ID_VERSION = "rq-id-v1";
    private static final int ID_HEX_DIGITS = 32;

    public ProviderRequest {
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(provider, "provider");
        items = List.copyOf(items);
        if (items.isEmpty()) {
            throw new IllegalArgumentException("a request has at least one item");
        }
        Set<String> keys = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            if (!items.get(i).key().equals(key(i + 1)) || !keys.add(items.get(i).key())) {
                throw new IllegalArgumentException("request keys must be k1..kN in request order");
            }
        }
    }

    /** The opaque key of the item at 1-based position {@code n}. */
    public static String key(int n) {
        return "k" + n;
    }

    /** The {@code rq-id-v1} request ID: the first 32 hex digits of SHA-256 over its inputs. */
    public static String id(String planDigest, ProviderName provider, String settingsFingerprint, int ordinal) {
        return CanonicalEncoder.sha256().list(5).text(ID_VERSION).text(planDigest).text(provider.id())
                .text(settingsFingerprint).integer(ordinal).hexDigest().substring(0, ID_HEX_DIGITS);
    }

    /** The key-to-effective-input mapping, in key order. */
    public Map<String, String> keyToInput() {
        Map<String, String> map = new LinkedHashMap<>();
        items.forEach(i -> map.put(i.key(), i.effectiveInputId()));
        return map;
    }

    public List<String> keys() {
        return items.stream().map(RequestItem::key).toList();
    }

    /** The code points of the items' source texts. */
    public long textCodePoints() {
        return items.stream().mapToLong(RequestItem::sourceCodePoints).sum();
    }

    @Override
    public String toString() {
        return "ProviderRequest[requestId=" + requestId + ", provider=" + provider.id() + ", ordinal=" + ordinal
                + ", items=" + items.size() + ", glossary=" + (glossarySet != null) + "]";
    }
}
