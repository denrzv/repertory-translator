package com.github.denrzv.repertorytranslator.application.glossary;

import java.nio.file.Path;

/** Opens the glossary store under the lock, or read-only without it. */
public interface GlossaryStorage {

    GlossaryStore openGlossaryForWrite(Path workspace);

    GlossaryQueries openGlossaryForRead(Path workspace);
}
