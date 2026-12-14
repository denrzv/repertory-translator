package com.github.denrzv.repertorytranslator.domain.provider;

/** An external HTTP operation. Each one needs its own dispatch permit. */
public enum Operation {
    /** One translation request. */
    TRANSLATE,
    /** Listing DeepL glossaries. */
    GLOSSARY_LOOKUP,
    /** Retrieving the entries of one DeepL glossary. */
    GLOSSARY_ENTRIES,
    /** Creating one DeepL glossary. */
    GLOSSARY_CREATE
}
