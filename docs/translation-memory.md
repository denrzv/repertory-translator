# Translation memory

Translation memory (M2, OpenSpec change `translation-memory`) turns supplied Russian labels of published snapshots into immutable, provenance-preserving **evidence**, and answers, for each source row, whether that evidence may be reused, only suggested, or offered as a hint. It sends nothing to external services, stores no translations of its own, and never treats agreement as human review.

A reuse decision describes evidence and context agreement only. It is not a human review or an accuracy judgment, and every lookup report says so.

## Commands

| Command | Writes | Purpose |
|---|---|---|
| `memory build --dataset <id> [--snapshot <ref>] [--all-scopes]` | yes | Record evidence from the supplied labels of one published snapshot. |
| `memory lookup --dataset <id> [--snapshot] [--revision <n>] [--rows gaps\|all] [--all-scopes] [--row <key>]…` | no | Decide reuse per row; `--json` gives a summary, `--jsonl` one object per row in source order. |
| `memory status` | no | Evidence counts by origin, source dataset, reuse scope, status, flag reason and upstream class. |
| `memory evidence reject\|flag\|clear --evidence <id> --reason <text> [--preview]` | yes | Append a manual decision; `--preview` lists the affected rows and writes nothing. |
| `memory policy set --dataset <id> --cap <class>=<none\|suggestion\|hint>… --reason <text>` | yes | Append a policy version that caps reuse by upstream class. `memory policy list` shows every version. |
| `memory export --output <file> [--source-dataset <id>]… [--narrow-scope dataset:<id>]` | output file only | Write a bundle of one memory revision. |
| `memory import --input <file> [--narrow-scope dataset:<id>]` | yes | Import a bundle; creates a missing workspace. |
| `glossary candidates --dataset <id> …` | no | Report recurring source terms with observed translations. |
| `glossary approve`, `glossary retire`, `glossary list [--version <n>]` | approve and retire | Keep approved, versioned terminology decisions. |

Every command prints text by default and one JSON document with `--json`; `lookup` and `glossary candidates` also offer `--jsonl`, and passing both exits with code 2. Mutating commands take the workspace lock; read commands take none and see only published data.

## Evidence

Building memory reads every row of the selected scope that has a non-blank supplied label. The default working scope excludes rows whose scope is a `CHAPTER:` scope (for Synthesis, everything outside the main chapters 2–42); `--all-scopes` includes them. Each label becomes one evidence entry with:

- its origin (`SUPPLIED_LABEL`) and quality state `IMPORTED_UNVERIFIED`; nothing in M2 marks evidence as verified;
- its provenance: dataset, full snapshot reference, row key, native ID and source scope;
- its content: language pair (`<source>` → `ru`), path kind, verbatim source text, verbatim ancestor texts and the verbatim target text;
- the literal upstream tag (for Synthesis, `supplied_ru_source`) and the snapshot's three rights decisions;
- a **reuse scope**: `ANY_DATASET` when the snapshot's cross-dataset reuse right is `PERMITTED`, otherwise `DATASET:<its own dataset>`. A scope can be narrowed, never broadened.

### Evidence identity

`evidence_id` is the lowercase hex SHA-256 of the `canon-v1` encoding of the TEXT list `["tm-evidence-id-v1", origin, snapshotRef, rowKey, targetText]`, with the target text verbatim. The evidence rule version is deliberately not part of the ID, so a later rule reassesses the same entry and keeps its manual decisions. One implementation, `EvidenceId.of`, is used by build, export and import validation.

Golden value, pinned by a unit test: for `SUPPLIED_LABEL`, `demo:jsonl:1:` followed by 64 zeros, `r1` and `сон` the ID is

```
e1c9849f14e5fce6838d9bd84f4269cc51e2ce3087c5172b73ce73617bba8f4a
```

Building the same snapshot again adds nothing and publishes no revision.

### Automatic flags (`tm-evidence-v1`)

| Flag | Condition |
|---|---|
| `QUARANTINED_SOURCE` | The source row is quarantined. |
| `IDENTICAL_TO_SOURCE` | The target equals the source text under `tm-key-v1`. |
| `NO_CYRILLIC` | The target contains no Cyrillic letter. |
| `MIXED_SCRIPT_WORD` | A word (a maximal run of letters and combining marks) mixes Cyrillic and Latin letters. |
| `CORRUPTED_TEXT` | The target contains a control character or U+FFFD. |

Flags are stored, sorted by name, as an assessment per rule version. A build under a new rule version appends an assessment for existing entries that have none under that version, and publishes a revision even when it adds no evidence.

### Status replay

Status is computed, never stored. The automatic status is `FLAGGED` when the latest assessment at or before the revision read has a flag, else `ACTIVE`. Manual decisions at or before that revision are replayed in their per-entry order: `REJECT` sets the manual status to `REJECTED`; `FLAG` sets it to `FLAGGED` but never downgrades a rejection; `CLEAR` withdraws the manual status. The effective status is the stronger of the two, with `REJECTED` > `FLAGGED` > `ACTIVE`, so clearing a rejection leaves the automatic flags in force. Decisions are appended and never edited or deleted.

An entry is `INVALIDATED` instead when it was invalidated at or before the revision read (see [Snapshot registered after a bundle](#snapshot-registered-after-a-bundle)) or has no assessment at that revision. Build and import always write the `tm-evidence-v1` assessment with the entry, so a missing one means a damaged or hand-edited workspace and fails closed. No decision lifts `INVALIDATED`: decisions are still recorded, but the status stays.

## Matching

### Keys (`tm-key-v1`)

Keys compare text after Unicode NFC normalization, trimming of leading and trailing Unicode `White_Space`, and collapsing internal runs to one space. Case is not folded. Each key is the SHA-256 of the `canon-v1` list `["tm-key-v1", kind, sourceLanguage, …texts]`, so languages never collide. Stored and reported texts stay verbatim.

| Tier | Texts | Available for |
|---|---|---|
| `EXACT_PATH` | structure marker (`TREE` or `FLAT`), root … row | `RESOLVED` and `FLAT` rows |
| `CHAPTER_PARENT` | root, parent (or none), row | `RESOLVED` rows |
| `PARENT` | parent (or none), row | `RESOLVED` rows |
| `TEXT` | row | every row |

Keys contain no native IDs or row keys, so an identical path in another snapshot or dataset matches.

### Usable evidence

For a target row, a lookup considers evidence that is published at or before the revision read, whose reuse scope permits the target row's dataset, in the same language pair, and not taken from the row itself. `FLAGGED`, `REJECTED` and `INVALIDATED` evidence is counted as excluded, never as support. A quarantined target row is reported as `QUARANTINED` with its reasons and is never matched.

### Forms and support

At each tier the usable evidence is grouped into forms by normalized target text. A form's support is the number of distinct support units: an entry's `EXACT_PATH` key, or its evidence ID when it has none. Forms are ordered by descending support, then by normalized text in code-point order; the representative text is that of the form's smallest evidence ID.

### Decisions

The best (most specific) tier with usable evidence decides.

| Best tier | One form | Several forms |
|---|---|---|
| `EXACT_PATH` | `REUSABLE` if an entry is capped `NONE`; else `SUGGESTION` if one is capped `NONE` or `SUGGESTION`; else `HINT` | `CONFLICT` |
| `CHAPTER_PARENT` | `REUSABLE` if `agree-v1` passes; else as for `PARENT` | `CONFLICT` |
| `PARENT` | `SUGGESTION` if an entry is capped `NONE` or `SUGGESTION`; else `HINT` | `CONFLICT` |
| `TEXT` | `HINT` | `HINT` with every competing form |
| none | `NO_MATCH` | — |

`agree-v1` passes when the `CHAPTER_PARENT` tier has exactly one form, its support counted over `NONE`-capped evidence is at least 2, and the tier has no excluded evidence. Each result lists the evidence IDs it depends on; when a cap lowered the decision it is marked as capped by the upstream evidence policy, with the policy versions applied.

### Upstream classes and evidence policies

Rule `upstream-v1` classifies an entry by the last white-space-separated token of its literal tag, ignoring case: `path` → `PATH`, `parent+text` → `PARENT_TEXT`, `text` → `TEXT`, any other token → `UNRECOGNIZED`, a missing or blank tag → `MISSING`. Upstream provenance is not proof of accuracy or human review.

Each entry gets the cap that the policy of **its own source dataset** assigns to its class, in the policy version in force at the revision read. Without a stored policy the default `upstream-default-v1` applies:

| Class | Default cap |
|---|---|
| `PATH` | `NONE` |
| `PARENT_TEXT` | `SUGGESTION` |
| `TEXT`, `UNRECOGNIZED`, `MISSING` | `HINT` |

`NONE` means no additional restriction, not unconditional reuse: caps are applied after scope, status, quarantine, tier and conflict rules and can only lower a decision. `memory policy set` appends a version that keeps the current caps (or the defaults) for classes it does not name. Policies are applied at read time, so a change needs no rebuild, changes no evidence row, and never alters a historical lookup.

### Revisions and historical lookup

Every successful mutation publishes a memory revision: `BUILD`, `IMPORT`, `DECISION` or `POLICY`. A snapshot `import` that invalidates stored evidence also publishes an `IMPORT` revision, whose summary is `{"invalidatedBySnapshotImport": n}`. Revision IDs are never reused, including those of discarded staging work. `memory lookup --revision <n>` reads exactly the evidence, assessments, decisions and policy versions published at or before revision `n`; its `--jsonl` output stays byte-identical whatever is written later. Each `--jsonl` row carries its own provenance: `snapshot`, `revision`, `keyVersion`, `agreementVersion`, `upstreamVersion` and `policies` (the policy version in force for every source dataset of its forms, 0 for the default); `cappingPolicies` names the versions that lowered the decision. Without `--revision` the latest published revision is read (0 when memory is empty). An unknown, staging or discarded revision exits with code 2.

Builds and imports write in batches of 5,000 rows, each in its own short transaction, under a staging revision, and publish in one final transaction. Every mutating command, including `import`, first removes abandoned staging snapshots, staging memory revisions and managed temporary files left by a killed process.

## Bundles

`memory export` writes UTF-8 JSONL with `\n` line endings:

1. a header: `format` `repertory-memory-bundle`, `formatVersion` 1, `keyVersion` `tm-key-v1`, `evidenceIdVersion` `tm-evidence-id-v1`, `evidenceRule` `tm-evidence-v1`, `upstreamVersion` `upstream-v1`, `agreementVersion` `agree-v1` and `records`;
2. one record per entry in evidence ID order, with its full provenance, content, literal tag and `upstream-v1` class, reuse scope, rights, assessments and decisions in their recorded order;
3. a trailer with `records` and the `sha256` of every preceding byte.

The bundle holds no export time, no workspace path, no revision IDs and no evidence policies. Exporting an unchanged workspace twice gives byte-identical files, and an export → import → export round trip is byte-identical. `--narrow-scope dataset:<id>` turns `ANY_DATASET` into `DATASET:<id>` and omits entries that do not permit that dataset. The summary counts entries whose redistribution right is not `PERMITTED`: a bundle is a local transfer file and must not be redistributed for them. `INVALIDATED` entries are omitted and counted, so evidence contradicted by a local snapshot never travels with its disputed rights.

`memory import` validates a private copy of the bundle completely before writing anything: strict parsing (no BOM, valid UTF-8, no duplicate or unknown fields, exact types), known format and rule versions, counts and digest, canonical evidence IDs, `SUPPLIED_LABEL` origin, a class that matches its tag, and a reuse scope that the record's own rights allow (exactly `DATASET:<its dataset>` unless cross-dataset reuse is `PERMITTED`). Every record must carry exactly one `tm-evidence-v1` assessment, and its flags other than `QUARANTINED_SOURCE` must be those the rule computes from the record's own source and target text. When a record's snapshot is published locally, its provenance, context, rights, label and tag must equal the local row's, its whole assessment must equal the flags computed for the local row (so `QUARANTINED_SOURCE` matches its quarantine) and its scope must not exceed the local rights; records of absent snapshots are counted as unverified provenance, with `QUARANTINED_SOURCE` taken as supplied. Existing entries keep their stored scope, status and decisions; one with different content rejects the import. Importing the same bundle twice adds nothing. If the bundle changes before publication, nothing becomes visible and the command exits with code 3.

### Snapshot registered after a bundle

A bundle can be imported before the snapshot its records name. When `repertory import` later registers that snapshot, the local registration is authoritative: before publishing it, the import compares every stored entry naming the snapshot with its rows exactly as bundle import would, and invalidates each entry that disagrees (`SOURCE_MISMATCH`, `RIGHTS_MISMATCH` or `ASSESSMENT_MISMATCH`). The invalidations are staged under an `IMPORT` memory revision and published in the snapshot's own publishing transaction, so no reader ever sees the snapshot while a contradicted entry is still usable. The import summary reports the count (`memoryReconciliation` in JSON). Invalidation is append-only: the entry, its assessments and decisions are unchanged and lookups at earlier revisions reproduce exactly. When nothing disagrees, no revision is appended. `memory build` applies the same check to every existing entry it meets, so a workspace written before this check existed is invalidated on its next build. In the other order, a snapshot registered first makes a disagreeing bundle import fail with exit code 3.

### File safety

Export writes `.<name>.<random>.tmp` beside the output, forces it to disk and publishes it with a hard link, which fails if the destination exists; it never renames over a file. An existing output or one inside the workspace is refused with exit code 2; a destination that appears during the export exits with code 3 and is left unchanged; any failure removes the temporary file. A file system without hard links fails the export. Inputs and bundles are opened only for reading.

### Trusted local bundle assumption

A bundle is treated as a local file supplied by the workspace owner. The digest detects corruption, not forgery or authorization, and rights claimed by records without a local snapshot are trusted as supplied. Bundles are not signed. Every import summary repeats this.

## Glossary

`glossary candidates` (rule `gloss-cand-v1`) splits normalized source texts of eligible rows into lower-cased words of letters, digits and combining marks, and counts contiguous terms of 1 to `--max-words` words that neither start nor end with a stop word (fixed `en` and `de` lists). Frequency counts rows; gap frequency counts rows without a supplied label. Each candidate lists target forms only from usable evidence whose whole normalized source text equals the term, ignoring case, with support per upstream class, and the number of usable entries containing the term. Candidates are never stored.

Approved entries are owner decisions for a language pair, optionally limited to a dataset and a chapter context. Each approval or retirement creates the next glossary version; entries are never edited or deleted, and `glossary list --version <n>` shows any past version. Glossary entries are not memory evidence and never count as support. The workspace has no request cache.
