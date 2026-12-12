package com.github.denrzv.repertorytranslator.domain.coverage;

/**
 * A coverage scope. Synthesis rows belong to {@code MAIN} (chapters 2 to 42) or to {@code CHAPTER:<id>}; the
 * report ends with {@code TOTAL}. Other snapshots have the single scope {@code ALL}.
 */
public record Scope(String key, String chapterId, String displayName) {

    public static final String MAIN = "MAIN";
    public static final String TOTAL = "TOTAL";
    public static final String ALL = "ALL";
    public static final String CHAPTER_PREFIX = "CHAPTER:";

    /** Returns the scope key of a chapter. */
    public static String chapterKey(String chapterId) {
        return CHAPTER_PREFIX + chapterId;
    }

    /** Returns the scope key of a Synthesis chapter: {@code MAIN} for chapters 2 to 42, else its own key. */
    public static String synthesisKey(long chapterId) {
        return chapterId >= 2 && chapterId <= 42 ? MAIN : chapterKey(Long.toString(chapterId));
    }
}
