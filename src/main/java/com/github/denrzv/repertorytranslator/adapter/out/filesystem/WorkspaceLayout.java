package com.github.denrzv.repertorytranslator.adapter.out.filesystem;

import java.nio.file.Path;
import java.util.regex.Pattern;

/** Names of the files the application owns inside a workspace directory (design D5, D13). */
public final class WorkspaceLayout {

    public static final String DATABASE = "workspace.sqlite";
    public static final String DATABASE_JOURNAL = "workspace.sqlite-journal";
    public static final String LOCK = "workspace.lock";
    public static final String TMP = "tmp";

    /** Reserved name of a managed temporary file: {@code import-<UUID>.sqlite}. */
    public static final Pattern TEMPORARY_NAME = Pattern.compile(
            "import-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.sqlite");

    private WorkspaceLayout() {
    }

    /** Returns the workspace database path. */
    public static Path database(Path workspace) {
        return workspace.resolve(DATABASE);
    }
}
