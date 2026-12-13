package com.github.denrzv.repertorytranslator.application.planning;

/**
 * Encodes a report tree of ordered maps, lists, texts, integers, booleans and nulls as compact JSON. The same
 * encoding is stored at creation and printed by preview, so stored and previewed output are byte-identical.
 */
public interface ReportCodec {

    String encode(Object tree);
}
