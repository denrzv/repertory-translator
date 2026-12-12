/**
 * Outbound adapters: implementations of application ports for external systems (DeepL, OpenAI, SQLite,
 * export files). Empty in M0.
 *
 * <p>Allowed dependencies: {@code application}, {@code domain} and adapter-specific libraries.
 * This is the only layer allowed to use network client APIs. Sub-packages must not depend on each other.
 */
package com.github.denrzv.repertorytranslator.adapter.out;
