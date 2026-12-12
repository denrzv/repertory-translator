package com.github.denrzv.repertorytranslator.application.glossary;

import com.github.denrzv.repertorytranslator.domain.glossary.GlossaryEntry;
import java.util.List;
import java.util.Optional;

/** Read-only glossary access. */
public interface GlossaryQueries extends AutoCloseable {

    /** The current glossary version, or 0 when none exists. */
    int currentVersion();

    /** Every entry approved at or before {@code version}, with retirements at or before it, by version. */
    List<GlossaryEntry> entries(int version);

    @Override
    void close();
}
