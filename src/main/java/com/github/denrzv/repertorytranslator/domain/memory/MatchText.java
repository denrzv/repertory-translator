package com.github.denrzv.repertorytranslator.domain.memory;

import com.github.denrzv.repertorytranslator.domain.coverage.Text;
import java.text.Normalizer;

/**
 * The {@code tm-key-v1} match normalization: Unicode NFC, leading and trailing {@code White_Space} removed and
 * internal runs collapsed to one U+0020, without case folding. It is used for keys only; stored text stays
 * verbatim.
 */
public final class MatchText {

    /** The key normalization version. */
    public static final String VERSION = "tm-key-v1";

    private MatchText() {
    }

    /** Returns the normalized match form of {@code text}. */
    public static String normalize(String text) {
        String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
        StringBuilder out = new StringBuilder(nfc.length());
        boolean pendingSpace = false;
        for (int i = 0; i < nfc.length(); ) {
            int codePoint = nfc.codePointAt(i);
            i += Character.charCount(codePoint);
            if (Text.isWhiteSpace(codePoint)) {
                pendingSpace = !out.isEmpty();
            } else {
                if (pendingSpace) {
                    out.append(' ');
                    pendingSpace = false;
                }
                out.appendCodePoint(codePoint);
            }
        }
        return out.toString();
    }
}
