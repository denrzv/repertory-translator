/**
 * Inbound source adapters: readers that turn source files into source records. Sub-packages {@code synthesis},
 * {@code jsonl} and {@code oorep} share the strict decoding, contract-verification and SQLite read-only helpers
 * of this package. Diagnostics never contain label text.
 */
package com.github.denrzv.repertorytranslator.adapter.in.source;
