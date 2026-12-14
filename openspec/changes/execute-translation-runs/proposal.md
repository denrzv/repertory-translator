# M5 Lite — Execute translation runs

## Why

[Issue #4](https://github.com/denrzv/repertory-translator/issues/4) connects the stored plans and offline previews from M3–M4 to a usable Russian localization. Operators need to resume interrupted work without resending a potentially billable request, account for each charge and export successful results separately from the source.

## What Changes

Execute a published plan sequentially with DeepL or the offline mock. Revalidate local memory, checkpoint work around each request and keep financial holds independent of translation outcomes. The [operator guide](../../../docs/execution.md) demonstrates the synthetic offline path.

## Capabilities

### New Capabilities
- `run-execution` covers immutable context, workspace ownership, work items, recovery, provenance and active selections.
- `budget-accounting` covers reservations, usage, balances, holds and owner decisions.

### Modified Capabilities
- `cli-contract` adds `run start`, `resume`, `status`, `reconcile` and successful-result JSONL `export`.
- `workspace-storage` adds staged publication, transactional checkpoints, recovery and indexed reads.
- `dispatch-authorization` binds dispatch to the verified context, current rights and evidence, single-use permits and persistent reservations.

## Impact

V005 adds execution and accounting storage. V006 adds two indexes. There are no new runtime dependencies or changes to registered rights or source data. Real Synthesis external processing remains unknown and blocked. Acceptance uses synthetic fixtures, mock and localhost WireMock only.

## Non-goals

OpenAI remains dormant. M5 Lite excludes concurrent scheduling, automatic retries, rollback, remote glossary operations, extra reports, request caching and billing guarantees. Requests requiring remote glossaries are refused intact. The pilot, quality checks and optional SQLite sidecar follow the [roadmap](../../../docs/roadmap.md).
