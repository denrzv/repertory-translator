package com.github.denrzv.repertorytranslator.application.memory;

import com.github.denrzv.repertorytranslator.domain.coverage.Scope;

/**
 * The default working scope of a snapshot: chapters 2 to 42 ({@code MAIN}) for Synthesis and every row of
 * other snapshots ({@code ALL}). Rows of {@code CHAPTER:<id>} scopes are included only with {@code --all-scopes}.
 */
public final class WorkingScope {

    /** The summary name of the default selection. */
    public static final String DEFAULT = "DEFAULT";
    /** The summary name of the {@code --all-scopes} selection. */
    public static final String ALL_SCOPES = "ALL_SCOPES";

    private WorkingScope() {
    }

    public static boolean includes(String rowScope, boolean allScopes) {
        return allScopes || !rowScope.startsWith(Scope.CHAPTER_PREFIX);
    }

    public static String name(boolean allScopes) {
        return allScopes ? ALL_SCOPES : DEFAULT;
    }
}
