package com.github.denrzv.repertorytranslator.domain.memory;

import java.util.EnumSet;
import java.util.Set;

/** The {@code tm-evidence-v1} rule (design D4). */
public final class EvidenceFlagger implements EvidenceRule {

    /** The rule version. */
    public static final String VERSION = "tm-evidence-v1";
    private static final int REPLACEMENT_CHARACTER = 0xFFFD;

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public Set<EvidenceFlag> assess(String sourceText, String targetText, boolean quarantined) {
        Set<EvidenceFlag> flags = EnumSet.noneOf(EvidenceFlag.class);
        if (quarantined) {
            flags.add(EvidenceFlag.QUARANTINED_SOURCE);
        }
        if (MatchText.normalize(sourceText).equals(MatchText.normalize(targetText))) {
            flags.add(EvidenceFlag.IDENTICAL_TO_SOURCE);
        }
        if (targetText.codePoints().noneMatch(EvidenceFlagger::isCyrillicLetter)) {
            flags.add(EvidenceFlag.NO_CYRILLIC);
        }
        if (hasMixedScriptWord(targetText)) {
            flags.add(EvidenceFlag.MIXED_SCRIPT_WORD);
        }
        if (targetText.codePoints().anyMatch(EvidenceFlagger::isCorrupt)) {
            flags.add(EvidenceFlag.CORRUPTED_TEXT);
        }
        return flags;
    }

    /** A word is a maximal run of letters and combining marks. */
    static boolean hasMixedScriptWord(String text) {
        boolean cyrillic = false;
        boolean latin = false;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            i += Character.charCount(codePoint);
            if (!isWordPart(codePoint)) {
                cyrillic = false;
                latin = false;
                continue;
            }
            cyrillic |= isCyrillicLetter(codePoint);
            latin |= isLatinLetter(codePoint);
            if (cyrillic && latin) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWordPart(int codePoint) {
        int type = Character.getType(codePoint);
        return Character.isLetter(codePoint) || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK;
    }

    private static boolean isCyrillicLetter(int codePoint) {
        return Character.isLetter(codePoint)
                && Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.CYRILLIC;
    }

    private static boolean isLatinLetter(int codePoint) {
        return Character.isLetter(codePoint)
                && Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN;
    }

    private static boolean isCorrupt(int codePoint) {
        return Character.getType(codePoint) == Character.CONTROL || codePoint == REPLACEMENT_CHARACTER;
    }
}
