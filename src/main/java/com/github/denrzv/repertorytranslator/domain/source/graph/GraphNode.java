package com.github.denrzv.repertorytranslator.domain.source.graph;

import com.github.denrzv.repertorytranslator.domain.source.NativeId;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import com.github.denrzv.repertorytranslator.domain.source.SourceRubric;
import com.github.denrzv.repertorytranslator.domain.source.TypedValue;

/** The light per-row state kept in memory for graph validation (design D8). */
public record GraphNode(RowKey rowKey, long sourcePosition, NativeId nativeId, NativeId parentNativeId,
        TypedValue chapter, Long level, String sourceText) {

    /** Returns the graph node of a source rubric. */
    public static GraphNode of(SourceRubric rubric) {
        return new GraphNode(rubric.rowKey(), rubric.sourcePosition(), rubric.hierarchy().nativeId(),
                rubric.hierarchy().parentNativeId(), rubric.hierarchy().chapterNativeId(),
                rubric.hierarchy().level(), rubric.sourceText());
    }
}
