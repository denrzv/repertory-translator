# ADR-006 — Provider-independent pipeline

Status: Accepted by the project owner on 2026-12-12

## Context

The preferred provider and strategy require benchmark evidence.

## Decision

Use ports with mock, DeepL and OpenAI adapters. Keep planning offline and external dispatch opt-in.

## Consequences

Provider-specific response mapping and limits require independent contract tests.
