package com.github.denrzv.repertorytranslator.domain.glossary;

/** A term with its frequency (rows containing it) and gap frequency (such rows without a supplied label). */
public record TermCount(String term, int words, long frequency, long gapFrequency) {
}
