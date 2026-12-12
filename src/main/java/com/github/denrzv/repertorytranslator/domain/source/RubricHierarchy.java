package com.github.denrzv.repertorytranslator.domain.source;

/**
 * The hierarchy values of one rubric as the source holds them. {@code parentNativeId} is null for a root;
 * {@code chapterNativeId}, {@code level} and {@code ordinal} may be null when the source has none.
 */
public record RubricHierarchy(NativeId nativeId, NativeId parentNativeId, TypedValue chapterNativeId, Long level,
        Long ordinal) {

    public RubricHierarchy {
        java.util.Objects.requireNonNull(nativeId, "nativeId");
        chapterNativeId = chapterNativeId == null ? TypedValue.NULL : chapterNativeId;
    }
}
