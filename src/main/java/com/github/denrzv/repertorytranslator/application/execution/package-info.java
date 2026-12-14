/**
 * Resumable execution (execute-translation-runs): ports for run and transaction-bound candidate persistence, the run
 * orchestrator with its two atomic checkpoint transactions, sequential resume under the workspace lock and owner
 * reconciliation of unresolved charges. M5 Lite has no concurrent scheduler, automatic retry or rollback service.
 */
package com.github.denrzv.repertorytranslator.application.execution;
