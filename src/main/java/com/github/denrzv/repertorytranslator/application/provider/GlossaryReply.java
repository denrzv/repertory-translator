package com.github.denrzv.repertorytranslator.application.provider;

import com.github.denrzv.repertorytranslator.domain.provider.GlossaryEntrySet;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import java.util.List;
import java.util.Objects;

/** The parsed reply to one DeepL glossary operation, or its typed failure. */
public sealed interface GlossaryReply {

    /** One dictionary of a glossary: its language pair, as DeepL reports it, and its entry count. */
    record Dictionary(String sourceLanguage, String targetLanguage, long entryCount) {
    }

    /** A listed glossary's metadata. */
    record Glossary(String glossaryId, String name, List<Dictionary> dictionaries) {

        public Glossary {
            Objects.requireNonNull(glossaryId, "glossaryId");
            dictionaries = List.copyOf(dictionaries);
        }
    }

    /** {@code GLOSSARY_LOOKUP}: every listed glossary. */
    record Listed(List<Glossary> glossaries) implements GlossaryReply {

        public Listed {
            glossaries = List.copyOf(glossaries);
        }
    }

    /** {@code GLOSSARY_ENTRIES}: the dictionary's entries, parsed strictly from TSV. */
    record Entries(List<GlossaryEntrySet.Pair> pairs) implements GlossaryReply {

        public Entries {
            pairs = List.copyOf(pairs);
        }

        @Override
        public String toString() {
            return "Entries[" + pairs.size() + "]";
        }
    }

    /** {@code GLOSSARY_CREATE}: the created glossary as the {@code 201} response describes it. */
    record Created(Glossary glossary) implements GlossaryReply {
    }

    /** The operation failed or was refused; nothing in it is glossary content. */
    record Failed(ProviderOutcome.Failed failure) implements GlossaryReply {
    }
}
