package com.github.denrzv.repertorytranslator.application.importing;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** The available source readers by adapter ID. */
public final class SourceReaders {

    private final Map<String, SourceReader> byId;

    public SourceReaders(List<SourceReader> readers) {
        this.byId = readers.stream().collect(Collectors.toUnmodifiableMap(SourceReader::adapterId, Function.identity()));
    }

    /** Returns the reader for {@code adapterId}, or throws {@link InvalidRequest}. */
    public SourceReader get(String adapterId) {
        SourceReader reader = byId.get(adapterId);
        if (reader == null) {
            throw new InvalidRequest("unknown adapter: expected one of " + byId.keySet().stream().sorted().toList());
        }
        return reader;
    }
}
