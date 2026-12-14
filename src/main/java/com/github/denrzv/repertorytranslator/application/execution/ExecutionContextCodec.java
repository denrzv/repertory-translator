package com.github.denrzv.repertorytranslator.application.execution;

import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContextContent;

/** Encodes and strictly decodes the frozen execution context content (canonical JSON). */
public interface ExecutionContextCodec {

    String encode(ExecutionContextContent content);

    /**
     * Decodes and validates the strict schema.
     *
     * @throws IllegalArgumentException when the JSON is malformed, has unknown or missing fields or violates the
     *     context invariants; messages never echo context text
     */
    ExecutionContextContent decode(String json);
}
