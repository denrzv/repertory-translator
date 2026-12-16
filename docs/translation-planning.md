# Translation planning (M3)

M3 turns a published snapshot, the translation memory and the glossary into a reproducible, ordered work list with offline cost estimates. It contacts no provider, reads no credential and changes no source data. The behavior is specified in [`openspec/specs/`](../openspec/specs) (`translation-planning`, `path-priority`, `cost-estimation`, and the updated `glossary`, `cli-contract` and `workspace-storage`); the change is archived at [`openspec/changes/archive/2026-12-13-translation-planning`](../openspec/changes/archive/2026-12-13-translation-planning).

## Commands

```sh
JAR=target/repertory-translator-*.jar
java -jar $JAR import --adapter jsonl --dataset synthetic-tree --input examples/rubrics.jsonl
java -jar $JAR memory build --dataset synthetic-tree

java -jar $JAR plan preview --dataset synthetic-tree
java -jar $JAR plan preview --dataset synthetic-tree --memory-only --json
java -jar $JAR plan preview --dataset synthetic-tree --profile examples/estimate-profile.example.json --budget EUR:100.00
java -jar $JAR plan create --dataset synthetic-tree --profile examples/estimate-profile.example.json --json
java -jar $JAR plan list
java -jar $JAR plan show --plan 1 --jsonl
java -jar $JAR glossary approve --source-language en --target-language ru --source-term "rain" \
    --target-term "дождь" --preview --json
```

- `plan preview` computes a plan and prints it. It takes no lock and writes nothing.
- `plan create` computes the same plan under the workspace lock and stores it, unless a published plan has the same digest (`ALREADY_PLANNED`, nothing written). A plan without scheduled items is not stored (exit 3).
- `plan show` and `plan list` are read-only. `show` prints the stored plan unchanged, plus a live "current versions" section.
- `--json` prints one document, `--jsonl` one object per item. Diagnostics go to stderr. Exit codes: 2 for invalid usage (unknown or ambiguous selector, bad option value such as a budget currency that is not an ISO 4217 code, missing profile file), 3 for rejected input or workspace (malformed profile, a profile whose values make a token, request or code-point count exceed a signed 64-bit integer, empty plan, held lock, pending migration). An unrepresentable estimate is rejected, never reported with wrapped or negative counts.

## Translation scope

Plans translate rubric and symptom labels only: the rows of the snapshot. Remedy names, remedy abbreviations, native identifiers, grades and rubric-remedy relationships never become items, units or effective-input content, and planning never writes to their tables. Remedy links are read only to flag rows for the remedy-linked projection.

## Selection, modes and routes

Selection is the working scope (Synthesis chapters 2–42 by default, everything with `--all-scopes`) intersected with each filter type that is given. Values of one type are united:

| Option | Selects |
|---|---|
| `--chapter <native id>` | rows of the chapter (outside the working scope only with `--all-scopes`) |
| `--subtree <row key>`, `--subtree-id <native id>` | a row and every row below it |
| `--row <row key>`, `--id <native id>` | one row |
| `--term <words>` | rows whose source text contains the words in order, ignoring case (`term-match-v1`) |
| `--state missing\|supplied` | rows by label state |
| `--memory-decision <decision>` | rows by their memory decision at the pinned revision |

Native IDs are matched as rendered text, so an integer `7` and a text `"7"` are the same selector. A native ID that matches several rows is refused with the matching row keys; select one of them with `--row`.

Each selected row is then classified:
- **excluded**: quarantined, or without a resolved path. Reasons are counted.
- **preserved**: a supplied label in `--mode fill-missing` (the default).
- **scheduled**: every other row. In `--mode translate-all`, supplied rows are scheduled too (`suppliedScheduledUnchanged`), but no supplied label is ever overwritten; a later milestone stores candidates separately.

A scheduled item gets a route: `MEMORY` when the lookup at the pinned revision is `REUSABLE`, otherwise `PROVIDER`, or `UNMATCHED` with `--memory-only`. Memory-only plans disable provider dispatch, remote verification and fallback.

## Ranking and projection

Path coverage counts a row as complete when it and every ancestor are labeled. `PathGraph` keeps each row's exact number of missing nodes on its path and, when exactly one node is missing, which one. An item's credit is the number of rows whose only missing node it is. Counts are exact, never capped: a path with three gaps needs all three.

Items are ranked in rounds. Round 0 holds the `MEMORY` items. Each later round takes the `--rank-batch-size` items (default 100, 1–10,000) with the highest credit, breaking ties by depth, native ID (integers before text) and row key, then assumes them filled and updates the credits. `--priority source` keeps source order. A gap that is not scheduled (outside the selection, excluded or preserved) is never filled, so rows below it never count as complete.

Example from the PRD: `Mind` (labeled) > `anxiety` (gap) > `night` (labeled). `anxiety` has credit 2: filling it completes itself and `night`.

The report counts complete rows in the reporting scope at three stages:

| Stage | Assumes filled | Basis |
|---|---|---|
| `CURRENT` | nothing | `OBSERVED` |
| `AFTER_MEMORY` | `MEMORY` items | `ASSUMES_MEMORY_APPLIED` |
| `AFTER_PLAN` | `MEMORY` and `PROVIDER` items | `ASSUMES_MEMORY_APPLIED_AND_PROVIDER_ITEMS_FILLED` |

`UNMATCHED` items are never assumed filled. A memory-only plan reports the separate figure `HYPOTHETICAL_UNMATCHED_FILLED`, and its credits are labeled hypothetical. The same counts are given for rows with an eligible remedy link when the snapshot has remedy links. Projection is coverage arithmetic, not a quality claim (`NOT_A_QUALITY_CLAIM`).

## Units, hints and effective inputs

- **Translation unit** (`tu-id-v1`): what is translated, namely the language pair, the strategy (`TREE_LABEL` with the verbatim ancestor texts, or `FLAT_PATH`) and the verbatim source text.
- **Segment strategy** (`--flat-strategy segments`, rule `tp-flat-seg-v1`). This is opt-in; the default `path` leaves plans and digests unchanged.
  - A flat row's derived parent is the longest proper top-level prefix of its path that is itself a row of the snapshot. When several rows share that path, the one with the lowest source position is chosen.
  - The unit is a `TREE_LABEL` unit: its text is the verbatim remainder after that prefix, and the parent's verbatim path is its only ancestor. DeepL therefore receives the parent path as `context`, and siblings share a request. Rows without such a prefix keep their whole path.
  - Items record `flatParentRowKey`. The derivation exists only for translation; source rows, row keys and coverage are unchanged.
  - When a path in between is not a row, the remainder has several segments (about 29% of Publicum rows) and is sent as one text.
- **Glossary entries** (`gloss-apply-v1`): approved entries active at the pinned glossary version whose term occurs as a word sequence in the row, for the dataset and chapter context they allow. They are owner decisions, transmitted without an extra dataset right.
- **Transmitted hints** (`tm-hint-v1`): for `SUGGESTION` and `HINT` items, up to 3 target forms in lookup order. A form is transmitted only if every supporting evidence entry permits external processing. Cross-dataset reuse is a different right: evidence that may be *used* for a row may still be forbidden to *transmit*. Excluded forms are counted as `HINT_EXCLUDED_BY_RIGHTS`.
- **Effective input** (`tp-input-v1`): the unit plus the transmitted glossary entries and hint texts. Two items with the same unit can have different effective inputs, for example under different glossary versions. Volumes are counted once per distinct effective input.

Neither the unit nor the effective input is a request-cache key. Cache identity also needs the provider, model and request settings, and M5 defines it separately.

Each item also has a context hash (`tp-ctx-v1`) over its unit, effective input, applicable entries, memory decision, tier, the digest of its memory lookup result (`tp-lookup-v1`) and its eligibility values. M5 uses it to detect stale items.

## Dispatch eligibility

Eligibility (`tp-elig-v1`) is recorded per item and operation, at the pinned inputs:

| Operation | Applies to | `ELIGIBLE` when | Otherwise |
|---|---|---|---|
| local apply | `MEMORY` | always | — |
| remote translation | `PROVIDER` | the snapshot's external processing is `PERMITTED` | `BLOCKED:EXTERNAL_PROCESSING_NOT_PERMITTED` |
| remote verification | `PROVIDER`, `MEMORY` | not memory-only, the snapshot permits external processing, and for `MEMORY` every evidence entry of the reused form permits it | `BLOCKED:REMOTE_VERIFICATION_DISABLED`, `BLOCKED:EXTERNAL_PROCESSING_NOT_PERMITTED`, `BLOCKED:EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED` |

Operations that do not apply are `NOT_APPLICABLE`. A plan is `dispatchable` only when it has `PROVIDER` items and every one may be translated remotely; otherwise it states `NO_PROVIDER_ITEMS` or `EXTERNAL_PROCESSING_NOT_PERMITTED`. The report counts items per operation and value.

**Estimation hypothesis.** When the snapshot does not permit external processing, every remote operation is blocked, and strict estimates would show nothing. Effective inputs and estimates are therefore computed as if the snapshot permitted it (evidence from the same snapshot follows it; evidence from any other snapshot keeps its recorded right). The estimate then states `TARGET_SNAPSHOT_AUTHORIZATION_ASSUMED` and `ESTIMATE_GRANTS_NO_PERMISSION_TO_SEND`, next to `dispatchable: false`. Recorded rights and item eligibility are never changed. Never register a dataset with artificial `PERMITTED` rights to obtain estimates.

**Handoff to M5.** Eligibility is a planning-time statement (`PLANNING_TIME_ELIGIBILITY_ONLY`). Before dispatching anything, M5 must re-read the snapshot's rights and the current memory revision, drop hints and reused forms whose evidence was rejected, invalidated or lost its right, check glossary entries for retirement, and treat items whose recomputed context hash differs as stale.

## Estimates

Estimates (`estimate-v1`) are computed offline from a local profile and are never bills or billing bounds (`ESTIMATE_NOT_BILL`, `NOT_A_BILLING_BOUND`). Code points are counted on verbatim texts; providers may count differently.

### Profile

`examples/estimate-profile.example.json` shows the format. Its provider and model names are placeholders and its prices are fictitious. Since M4 its translation role bills `["SOURCE"]` only: DeepL bills the characters of the translated texts, not the `context` parameter or glossary terms (see [translation-providers.md](translation-providers.md)). Estimates made with the earlier example, which also billed `CONTEXT`, were higher; profiles you wrote yourself are unaffected. Every section is optional; decimals are JSON strings. The file is read once (at most 1 MiB), hashed with SHA-256 and parsed strictly: no byte-order mark, duplicate or unknown field, or wrong type.

| Section | Fields |
|---|---|
| `batching` | `maxItemsPerRequest`, `maxCodePointsPerRequest` |
| `assumptions` | `outputCodePointRatio` (positive), `highRiskShare` and `repairShare` (0–1), `maxRepairAttempts` (0–2) |
| `roles.translation\|verification\|repair` | `provider`, `model`, `price` (`unit` `CHARACTER` with `perMillion` and `billedComponents`, or `TOKEN` with `inputPerMillion`, `outputPerMillion` and `tokens`), each price with `currency` (an ISO 4217 code known to the Java standard library, such as `EUR`; case-sensitive) and `effectiveDate` |
| `tokens` | `codePointsPerToken`, `requestOverheadTokens`, `itemOverheadTokens`, `outputTokensPerItem` |

### Volumes and requests

| Component | Definition |
|---|---|
| `SOURCE` | code points of the source text |
| `CONTEXT` | code points of the ancestor texts; once per request group for translation |
| `GLOSSARY` | source plus target term code points of transmitted entries |
| `HINTS` | code points of transmitted hint forms |
| `OUTPUT` | `ceil(SOURCE × outputCodePointRatio)` |
| `CANDIDATE` | the text a verifier or repair receives: `OUTPUT`, or the reused form of a `MEMORY` item |

Translation requests group distinct effective inputs by their verbatim ancestor chain in plan order, split by the batching limits. An item larger than the code-point limit forms its own request and is counted as oversized.

### Verification and repair

Subjects are the distinct `PROVIDER` effective inputs and distinct `(unit, reused form)` pairs of `MEMORY` items whose verification is not blocked. With `N` subjects, the expected scenario verifies `V = H + S` (every high-risk item `H = ceil(highRiskShare × N)` plus a baseline sample `S` of 2 %, at least 20 and at most 200, capped by the population) and repairs `R = ceil(repairShare × V)` items up to `maxRepairAttempts` times. The conservative scenario verifies every subject and repairs every verified item `maxRepairAttempts` times. Each attempt is one repair and one verification of the repaired output. Sampled volumes are the population mean scaled to the count.

### Lines, totals and budget

Each line is evaluated in order:
1. `ZERO_NO_OPERATIONS` when no operation exists at all (for example every provider line of a memory-only plan, or repair with `maxRepairAttempts` 0, even when every verification subject is blocked by rights: the configuration, not a right, removes the repair operations).
2. `BLOCKED_BY_RIGHTS` when every operation is blocked by rights. A permission block is never shown as zero. Partly blocked lines are costed over the eligible subjects and state what they exclude.
3. `UNKNOWN` with every missing input as a reason (`NO_PROFILE`, `NO_ROLE:<role>`, `MISSING_ASSUMPTION:<name>`, `MISSING_BATCHING:<name>`).
4. Otherwise a known amount in the role's currency. A line is rounded up to 6 decimals once: a `TOKEN` line adds its exact input and output charges before rounding.

A plan without provider work has 0 translation requests, with or without a profile. The text output shows `UNKNOWN` and its reasons on every total that has an unknown line, including totals without any currency (no profile).

Totals are per scenario and currency, with the known partial sum when a line is unknown, and are `PARTIAL` (labeled `ELIGIBLE_WORK_ONLY`) when blocked work is excluded. `--budget <CURRENCY>:<amount>` compares both scenarios and reports `WITHIN`, `EXCEEDS` or `UNKNOWN` (`CURRENCY_MISMATCH`, `UNKNOWN_COST`, `BLOCKED_WORK_EXCLUDED`). It is reported, never enforced.

## Reproducibility

A plan's identity (`tp-id-v1`) is the digest of its canonical definition (snapshot, its three pinned rights, languages, mode, memory-only flag, normalized filters, priority, batch size, memory revision, glossary version, profile digest, budget and every rule version) and of its ordered items. Defaults are resolved before digesting: without `--memory-revision` or `--glossary-version` the latest is pinned, so the same command later gives a different digest after memory or glossary changes.

`plan create` stores the rendered report and every item object. For one plan and one application release:
- `plan show --plan <id> --jsonl` always prints the same bytes, whatever changes later in the workspace;
- in `--json`, the `plan` member is byte-identical; only `currentVersions` may change;
- `plan preview --jsonl` with the same inputs prints the same bytes as `plan show --jsonl` of the created plan.

A release that changes the report rendering must add a new report format and keep rendering `tp-report-v1` plans unchanged.

## Glossary preview

`glossary approve|retire --preview` runs the same validation as the change (a duplicate active entry or an unknown or retired entry fails identically, with exit 2), takes no lock and writes nothing. In one read transaction it reports:
- the glossary version `L` it read and the version `L+1` the change would create;
- per applicable snapshot, the rows where the entry would start or stop applying, by label state (`--jsonl` prints one object per row; `--all-scopes` widens the scope). Supplied labels are never changed by a glossary entry;
- the stored plans of the entry's language pair with an affected item, with the pinned version, `versionsBehind = L − pinned` and the affected item count. Only the change from `L` to `L+1` is evaluated. A retirement affects only plans whose items list the entry.

Stored plans never change: a glossary change reaches a plan only through a new plan. A change committed after the preview may create another version or be refused, because the real change validates again under the lock.

## M2 baseline and its consequences

Plans use M2 memory as it is: conservative reuse caps mean that `MEMORY` items are a small share of Synthesis gaps, so real plans are provider-heavy. `SUGGESTION` and `HINT` counts are reported so the potential of relaxed caps is visible; M7 decides on that with evidence.

## Known limitations

- Planning loads the whole snapshot, including row texts, into memory. On the real Synthesis file a main-scope preview peaked at about 670 MiB of heap and took about 11 s.
- The glossary preview loads each applicable snapshot in turn.
- `estimate-v1` grouping and token arithmetic are assumptions until M4 and M5 verify them; a new rule version would not change stored plans.
- Plans are never deleted. A main-scope Synthesis plan adds about 55,000 item rows and grew the workspace by about 144 MiB, mostly the stored per-item JSON that guarantees byte-identical `plan show` output, plus units and effective inputs. This is more than the design's estimate of a few MiB per plan.
