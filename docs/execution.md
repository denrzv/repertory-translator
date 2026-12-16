# Translation runs (M5 Lite)

M5 Lite runs one stored plan sequentially with checkpoints, a persistent ledger, local `MEMORY` apply and successful-only JSONL export. DeepL is the only real MVP provider; `mock` is offline, OpenAI dormant, external glossaries off, no retries.

## Offline packaged-JAR example

Build the JAR with `./mvnw -B -ntp clean verify`. Run the following from the repository root. It creates a fresh temporary workspace.

```sh
JAR=target/repertory-translator-0.1.0-SNAPSHOT.jar
WORK=$(mktemp -d)
WS="$WORK/workspace"
java -jar "$JAR" import --adapter jsonl --dataset synthetic-en --input examples/rubrics.jsonl \
    --workspace "$WS" --rights external-processing=permitted
java -jar "$JAR" plan create --dataset synthetic-en --workspace "$WS"
java -jar "$JAR" run start --plan 1 --provider mock --workspace "$WS"
java -jar "$JAR" run status --run 1 --workspace "$WS"
java -jar "$JAR" run resume --run 1 --workspace "$WS"
java -jar "$JAR" run quality --run 1 --workspace "$WS"
java -jar "$JAR" run quality --run 1 --limit 0 --json --workspace "$WS"
java -jar "$JAR" run export --run 1 --output "$WORK/results.jsonl" --workspace "$WS"
```

Early run ID (`repertory: run 1 executing`) goes to stderr only; stdout is the result (`--json`: one JSON document). Resume dispatches nothing; export writes deterministic successful-only JSONL outside `$WS` without overwriting, reports three non-redistributable (`UNKNOWN`) results and notice. Keep it local.

## States, resume and transactions

Work items (`DISPATCH`, `APPLY`, `BLOCKED`, `OVERSIZED`, `UNMATCHED`) move `PENDING` → `IN_FLIGHT` → `SUCCEEDED`/`FAILED`/`UNRESOLVED`; `STALE` marks changed inputs, `RETRY_WAIT` inert. Attempts bind request/contract/settings/payload/reservation; replays idempotent or refused. Runs are `ACTIVE`, `COMPLETED` or `UNRESOLVED`; `COMPLETED` needs terminal items and no hold.

Start, resume, reconcile hold the workspace lock (second process exits 3); status, quality and export are read-only. Resume verifies persisted bindings, skips terminal items, never resends `IN_FLIGHT` attempts and needs fresh translation-only `--opt-in` only for pending external work; mock/memory-only need none.

Each external operation uses two short transactions outside HTTP: **pre-dispatch** reserves and commits the `IN_FLIGHT` attempt/item before any request byte; **post-response** atomically commits outcome, usage, ledger, candidates, selection, item and run state. Local `MEMORY` apply uses one local transaction, no reservation/HTTP/credential.

| Crash boundary | Durable state | Resume behavior |
|---|---|---|
| Before the pre-dispatch commit | Work item `PENDING`, nothing sent | Dispatch the item once. |
| After the pre-dispatch commit, before the post-response commit | Attempt and work item `IN_FLIGHT`; billable reserve held | Never resend. A billable external attempt becomes `UNRESOLVED` with `AMBIGUOUS`/`IN_FLIGHT_RECOVERY` (reserve moved to `unresolved`) for owner reconciliation. A mock attempt recovers terminally as `FAILED` same reason, with no financial hold. |
| After the post-response commit | Outcome, candidate/selection and balances durable | Skip terminal work; process remaining pending items in plan order. |

## Memory-only runs

A `--memory-only` plan runs with `--provider mock`, no budget/reservation/opt-in/credential. Apply revalidates evidence (activity, scope, language/form, policy cap); failure records `STALE`. Memory candidates have origin `MEMORY`, quality `IMPORTED_UNVERIFIED`, evidence IDs and no external IDs. `UNMATCHED` records `UNMATCHED`; selections are append-only, supplied labels unchanged.

## Holds, reconciliation and rights

Billable runs keep a reservation and immutable events projected to exact scale-6 balances `available`, `outstanding`, `settled`, `unresolved`: `available = budget − settled − outstanding − unresolved`, possibly negative. `run status --run <id> [--json]` is read-only: state, counts, failures, balances and unresolved charges with IDs/amounts (`--jsonl` unsupported).

Reserve before dispatch; insufficient `available` fails `RESERVATION_EXHAUSTED` without sending. Reported usage settles from provider usage, releasing the rest; unknown cost/outcome holds in `unresolved`. Missing usage holds, preserving a successful candidate. A zero-amount hold still makes the run `UNRESOLVED`; it does not imply zero `available`.

Reconciliation is financial, independent of translation: `release` takes no amount, `settle` needs a reservation-currency amount, both need a non-empty reason. It updates the ledger atomically, marks only `UNRESOLVED` attempt/item `FAILED`, preserves `SUCCEEDED` results/candidates and original failures, recomputes state and never edits a translation. Repeats idempotent; conflicts refused.

These are alternative templates only for an actual unresolved charge on an external run, never operations on the completed mock example:

```sh
# Release:
java -jar "$JAR" run reconcile --run <actual-run-id> --attempt <attempt-id> --decision release \
    --reason "<reason>" --workspace "$WS"
# Settle:
java -jar "$JAR" run reconcile --run <actual-run-id> --attempt <attempt-id> --decision settle \
    --amount <CUR>:<amount> --reason "<reason>" --workspace "$WS"
```

Provider items need `external-processing=permitted`, else `run start` exits 3; never invent rights. Paid DeepL start requires `--settings`, `--budget <CUR>:<amount>` and `--opt-in translate`. Missing options or other opt-ins exit 2 before publication. For priced dispatch, pin a DeepL price profile matching the provider, model, unit and budget currency. Set `deepl.glossaries` to `false` for Lite. If the only pre-dispatch refusal is `NO_CREDENTIAL`, the pass stops with exit 2 and the item stays pending. Configure `DEEPL_AUTH_KEY` locally and resume the published run with fresh consent. The key is read only before send; opt-in never persisted. External glossaries disabled: no `GLOSSARY_*` call; such requests are refused unchanged.

`run export --run <id> --output <file> [--json]` writes deterministic successful-only JSONL atomically outside the workspace without overwriting or changing it. It reports partial coverage, failures, SHA-256 and non-`PERMITTED` redistribution count/notice (do not redistribute). Concurrency, retries, rollback, external glossaries and the SQLite sidecar stay deferred; no exactly-once billing.

## Quality review (M6 Lite)

`run quality --run <id> [--limit <n>] [--json]` and `run export` share one read-only check of every successful candidate. A candidate must match its run, plan, snapshot, row, unit, effective input and successful work item in both the frozen run context and the live plan rows, and it must have nonblank text. A missing, duplicate or mismatched result exits 3, and export then writes no file. Each export row carries sorted advisory `qualityFlags`: `ADDED_ANATOMY`, `MODALITY`, `NEGATION`, `NUMBER`, `RELIEF_STRENGTH`, `SCRIPT`, `SIDE`, `TIME`. Flat-path candidates can also carry two structural codes. `SEGMENTS_MERGED` means the target has fewer top-level comma segments than the source; extra Russian clause commas are not flagged. `INCONSISTENT_HEADING` means the row renders its first or second heading differently from the run's majority. Neither code judges correctness. Both are listed in alphabetical order with the others.

- **`targetPath`.** Rows of `--flat-strategy segments` plans, whose plan items record `flatParentRowKey`, also carry `targetPath`. It is the parent row's `targetPath`, then `, `, then the row's own `targetText`, built only from the same run's successful candidates. Every other row has `targetPath` `null`.
- **`PATH_INCOMPLETE`.** If the parent row has no successful candidate or no `targetPath`, the row's `targetPath` is `null` and it carries the advisory code `PATH_INCOMPLETE`.
- **Which flags apply.** `SEGMENTS_MERGED` compares each candidate's own source and target texts. `INCONSISTENT_HEADING` applies only to whole-path (`FLAT_PATH`) candidates. The report gives coverage, the checked and flagged counts and the counts by code, plus up to `--limit` (0–20, default 20) flagged candidate IDs in export order. Totals never depend on the limit. No label text is printed and nothing is written. Flags are lexical EN/DE→RU heuristics that miss paraphrases. An empty list is not verification, and candidate quality is never changed. Mock output echoes English source text, so mock candidates carry `SCRIPT`.

## Localization output (M8 Lite)

The `run export` JSONL is the localization output. A SQLite sidecar is deferred ([ADR-002](adr/002-immutable-sources.md)). A consumer should rely on these points:

- **Format.** Every row has `format` `repertory-run-export-v1`. Added fields keep the version. A renamed, removed or redefined field changes it.
- **Key.** `snapshotRef` (which contains the full input SHA-256), `rowKey` and `targetLanguage` identify a row and are unique in a file. `nativeId` is the source row's native ID, a JSON number or string as imported. It is for cross-reference only, because native IDs can collide. Check that `snapshotRef` names the source you load into.
- **Content.** Each row holds the target text, origin, creation `quality`, advisory `qualityFlags`, provenance (`candidateId`, run, plan, provider, model, request, effective input, unit, `evidenceIds`) and the snapshot's `redistribution` right. There is no source text.
- **Coverage.** Only successful results are rows. The `--json` summary reports `partial`, counts by kind and state, and failures by work-item position. `plan show --plan <id> --jsonl` lists every scheduled row key, so rows absent from the file are missing.
- **Integrity.** Keep the summary's `sha256` and compare it with the file, for example with `shasum -a 256 results.jsonl`. The file is published atomically under a new name and never overwritten.
- **Rights.** Local export grants no redistribution permission. Follow the notice for rows whose `redistribution` is not `PERMITTED`.
