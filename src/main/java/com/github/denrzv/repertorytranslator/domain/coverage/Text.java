package com.github.denrzv.repertorytranslator.domain.coverage;

/** Text measures used by coverage. */
public final class Text {

    private Text() {
    }

    /**
     * Returns true when {@code value} is null or every code point has the Unicode {@code White_Space} property
     * (space separators, line and paragraph separators, U+0009 to U+000D and U+0085).
     */
    public static boolean isBlank(String value) {
        return value == null || value.codePoints().allMatch(Text::isWhiteSpace);
    }

    /** Returns the number of Unicode code points of {@code value}, or 0 for null. */
    public static long codePoints(String value) {
        return value == null ? 0 : value.codePointCount(0, value.length());
    }

    /** Returns true for a code point with the Unicode {@code White_Space} property. */
    public static boolean isWhiteSpace(int codePoint) {
        return Character.isSpaceChar(codePoint) || (codePoint >= 0x09 && codePoint <= 0x0D) || codePoint == 0x85;
    }
}
