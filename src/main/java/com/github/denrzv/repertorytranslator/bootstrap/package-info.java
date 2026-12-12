/**
 * Composition root: wires adapters, application services and infrastructure such as logging, and hosts
 * the process entry point.
 *
 * <p>Allowed dependencies: every layer. Only {@code Main} may touch the process's standard streams.
 */
package com.github.denrzv.repertorytranslator.bootstrap;
