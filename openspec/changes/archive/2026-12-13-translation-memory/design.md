# Design

## Context

M1 delivered immutable snapshots in a SQLite workspace (`V001__source_import.sql`): `source_rubric` keeps the supplied Russian label, comment and upstream tag verbatim; `rubric_path` keeps the path kind, the ancestor row keys (`ancestors_json`), eligibility and quarantine reasons; `dataset_snapshot` keeps the three rights decisions. Mutating commands take `workspace.lock`, write in batches of at most 5,000 rows under a `STAGING` marker and publish in one short transaction; reading commands take no lock and refuse pending migrations. ADR-004 and ADR-005 and `docs/translation-memory.md` set the policy; the specs in this change define the behavior. See proposal.md for motivation and scope.

On the inspected Synthesis snapshot the default scope holds about 123,700 supplied labels and 55,300 gaps (`docs/discovery/synthesis.md`), so builds, lookups and candidate extraction must stream and batch rather than hold the whole workspace in memory.

## Goals / Non-Goals

**Goals:**
- Evidence, decisions and glossary entries are append-only; every report is reproducible from a stated memory revision.
- Matching is exact (normalized) and explainable: tier, forms, support, exclusions and dependencies.
- Permission checks happen where evidence becomes usable, not only at export.

**Non-Goals:**
- A materialized aggregate "memory entry" table. Forms and support are computed per lookup from indexed keys (see D3).
- Request cache, translation units, candidates and active translations (M3–M5).
- Performance tuning beyond streaming and batching; the opt-in real-snapshot check measures it once.

## Decisions

### D1 — Packages and ports

- `domain.memory`: `MatchText` (`tm-key-v1` normalization), `ContextKeys` and `KeyKind` (`EXACT_PATH`, `CHAPTER_PARENT`, `PARENT`, `TEXT`), `Evidence`, `EvidenceId`, `ReuseScope`, `EvidenceFlag` and `EvidenceFlagger`, `Decision` and `EvidenceStatus`, `UpstreamClass` (`upstream-v1`), `PolicyCap`, `EvidencePolicy` (with `upstream-default-v1`), `Tier`, `ReuseDecision`, `MatchResolver` with `AgreementRule` (`agree-v1`).
- `domain.glossary`: `TermTokenizer`, `StopWords` (fixed `en` and `de` lists, versioned with `gloss-cand-v1`), `CandidateExtractor`, `GlossaryEntry`.
- `application`: `WorkspaceMutation`, the shared mutation lifecycle used by `import` and every memory and glossary write (D10).
- `application.memory`: `BuildMemoryService`, `LookupService`, `EvidenceDecisionService` (with preview), `EvidencePolicyService`, `MemoryStatusService`, `ExportMemoryService`, `ImportMemoryService`; ports `MemoryStore` (writes under the lock), `MemoryQueries` (reads), `SnapshotRowSource` (target rows with ancestor texts), `BundleWriter`, `BundleReader`.
- `application.glossary`: `GlossaryCandidateService`, `GlossaryService`; port `GlossaryStore`.
- `adapter.out.sqlite`: repositories implementing the memory and glossary ports, and migration V002.
- `adapter.out.bundle`: new outbound adapter for the JSONL bundle format and atomic file output. It cannot use `adapter.out.sqlite` classes (ArchUnit forbids adapter-to-adapter dependencies), so it has its own Jackson codec.
- `adapter.in.cli`: `MemoryCommand` and `GlossaryCommand` groups, with `EvidenceCommand` nested under `memory`.

Alternative: put memory code in `application.importing` beside snapshots. Rejected; memory has its own lifecycle and ports.

### D2 — Context keys

Each key is the lowercase hex SHA-256 of the existing `canon-v1` typed, length-prefixed encoding of `["tm-key-v1", kind, sourceLanguage, structureMarker?, normalizedTexts…]`. Normalization: `Normalizer.Form.NFC`, strip leading and trailing Unicode `White_Space` (same definition as `domain.coverage.Text`), collapse internal runs to one U+0020; no case folding.

| Kind | Texts | Available for |
|---|---|---|
| `EXACT_PATH` | structure marker (`TREE` or `FLAT`), root … row | `RESOLVED`, `FLAT` |
| `CHAPTER_PARENT` | root, parent (or a none marker), row | `RESOLVED` |
| `PARENT` | parent (or none marker), row | `RESOLVED` |
| `TEXT` | row | all |

The structure marker keeps a flat row `Sleep` from matching a tree root `Sleep` at the exact-path tier; they still meet at `TEXT`. The source language is in every key, so `en` and `de` never collide even before filtering. A root row has `CHAPTER_PARENT` = (self, none, self); this is harmless because a root's `EXACT_PATH` always matches first.

Ancestor texts come from `rubric_path.ancestors_json` joined to `source_rubric` within the snapshot. `SnapshotRowSource` loads `(row_key → source_text)` for the snapshot once (about 250k strings on the real file) and streams rows in source order with their ancestor texts. Source order is `source_position`, the source rowid that M1 preserves, which may be negative down to `-2^63`; paging therefore reads an unbounded first page and continues with keyset pagination after the last position read, never from a sentinel.

Alternative: key by `path_digest` from M1. Rejected; it includes native IDs, so identical paths in another snapshot or dataset would never match.

### D3 — Storage (migration V002)

| Table | Key | Contents |
|---|---|---|
| `memory_revision` | `revision_id` (`AUTOINCREMENT`, never reused) | `kind` (`BUILD`, `IMPORT`, `DECISION`, `POLICY`), `status` (`STAGING`, `PUBLISHED`), `created_at`, `summary_json` |
| `memory_evidence` | `evidence_id` | `revision_id`, `origin`, `quality`, `dataset_id`, `snapshot_ref`, `row_key`, `native_id` (untyped column, as in V001), `source_scope`, `source_language`, `target_language`, `path_kind`, `source_text`, `context_json` (verbatim ancestor texts), `target_text`, `upstream_tag`, `reuse_scope`, three rights columns, `identity_version`, `bundle_sha256` (local only) |
| `memory_evidence_assessment` | `(evidence_id, evidence_rule)` | `seq` (per evidence, unique, append order), `revision_id`, `auto_flags_json` (sorted reason names) |
| `memory_evidence_key` | `(evidence_id, key_kind)` | `key_hash`; index `(key_kind, key_hash)` |
| `memory_evidence_decision` | `(evidence_id, seq)` | `kind` (`REJECT`, `FLAG`, `CLEAR`), `reason`, `decided_at`, `revision_id`, `source` (`LOCAL`, `BUNDLE`) |
| `memory_evidence_invalidation` (V003) | `evidence_id` | `revision_id`, `snapshot_ref`, `reason` (`SOURCE_MISMATCH`, `RIGHTS_MISMATCH`, `ASSESSMENT_MISMATCH`) |
| `memory_evidence_policy` | `(dataset_id, policy_version)` | `revision_id`, `caps_json` (all five classes, complete), `reason`, `created_at` |
| `glossary_version` | `version` | `kind` (`APPROVE`, `RETIRE`), `created_at` |
| `glossary_entry` | `entry_id` | language pair, `source_term`, `source_term_key`, `target_term`, `dataset_id`, `chapter_context`, `chapter_context_key`, `note`, `approved_in_version` |
| `glossary_retirement` | `entry_id` | `retired_in_version`, `reason` |

Evidence does not reference `dataset_snapshot` by foreign key, because imported evidence may come from a snapshot that is not in the workspace; it keeps the reference and rights as values. Revision foreign keys are enforced. No row in these tables is ever updated except a revision's `STAGING` → `PUBLISHED` transition; retirement is a separate row so glossary entries stay immutable.

Effective status is computed, not stored, by one domain function shared by lookup, preview, status, export and candidates. It is `INVALIDATED` when the entry has an invalidation with `revision_id ≤ R` or no assessment at R (fail closed: build and import always write an assessment in the revision that adds the entry, so a missing one means a damaged or hand-edited workspace); no decision lifts it, because it records disagreement with the authoritative local snapshot, not a quality opinion. Otherwise the automatic status comes from the entry's latest assessment at or before R. Decisions with `revision_id ≤ R` are replayed in `seq` order (`seq` is assigned per evidence in append order, and bundled decisions keep their bundle order): `REJECT` sets the manual status to `REJECTED`; `FLAG` sets it to `max(manual, FLAGGED)`, so it never downgrades a rejection; `CLEAR` resets it to none. The effective status is `max(automatic, manual)` with `REJECTED` > `FLAGGED` > `ACTIVE`. Computing it from decisions filtered by `revision_id ≤ R` gives every read a consistent view without a long read transaction.

Evidence rows store no cap or class: the class is derived from `upstream_tag` by `upstream-v1`, and the cap from the policy. The policy table stores every class in each version, so a version is self-contained; `policy set` copies the current caps (or the defaults) and overrides the given classes.

Alternative: a materialized `translation_memory` table of forms and support per key (listed in `docs/database-schema.md`). Rejected for M2: it must be recomputed on every decision and import and would duplicate the policy in SQL. `docs/database-schema.md` is updated to the delivered tables.

### D4 — Evidence identity and build pipeline

`evidence_id` = lowercase hex SHA-256 of the `canon-v1` encoding of a LIST of TEXT values `["tm-evidence-id-v1", origin, snapshotRef, rowKey, targetText]`, with the target text verbatim (not normalized). The two versions are separate concepts: `tm-evidence-id-v1` names this encoding and is part of the ID; `tm-evidence-v1` names which rows become evidence and how they are flagged, and is deliberately not part of the ID. Manual decisions are keyed by the ID, so a future rule version reassesses the same entry instead of creating a new one that would lose its rejections (see "Rule changes" below). One `EvidenceId.of(...)` in `domain.memory` is the only implementation; build, export and import validation all call it. A golden test pins the value for fixed inputs (`SUPPLIED_LABEL`, `demo:jsonl:1:` + 64 zeros, `r1`, `сон`), and the documented value is recorded in `docs/translation-memory.md`.

Build follows the shared mutation lifecycle (D10): lifecycle prologue → resolve the snapshot → create a `STAGING` revision → stream rows of the selected scope with a non-blank supplied label → compute flags, scope and keys → for a new ID insert the evidence, its keys and its assessment; for an existing published ID first verify it against the row (D12): an entry already invalidated is counted and skipped, a disagreeing one is invalidated in this revision and counted, and only an agreeing one gains an assessment when this rule version has none (an existing one must be identical) → batches of 5,000 → if neither evidence nor assessments were added, discard the staging revision; otherwise publish it in one transaction. No transaction spans more than one batch.

Flags (`EvidenceFlagger`): `QUARANTINED_SOURCE` from `rubric_path.eligibility`; `IDENTICAL_TO_SOURCE` by `tm-key-v1` equality; `NO_CYRILLIC` when no code point is a letter of `UnicodeScript.CYRILLIC`; `MIXED_SCRIPT_WORD` when a maximal run of letters and combining marks contains both Cyrillic and Latin letters; `CORRUPTED_TEXT` for `Character.getType == CONTROL` or U+FFFD. Flags are stored sorted by name in a `memory_evidence_assessment` row for the rule version.

Rule changes: `BuildMemoryService` takes the `EvidenceRule` as a constructor dependency (production wires `tm-evidence-v1`). For an existing ID it appends an assessment only when that rule version has none; an existing assessment for the same version must be identical. Status replay uses the assessment with the greatest `revision_id ≤ R`, so historical reads are unchanged. M2 ships one rule; tests inject a test-only rule to prove that a rejection survives and that a new flag applies only from its revision on. A future rule that selects additional rows adds evidence only for those rows.

### D5 — Lookup and preview

`LookupService` resolves R once: `--revision`, else the greatest published `revision_id`, else 0. A requested R that does not exist, or whose row is `STAGING` or was discarded (IDs are never reused, so a gap means discarded), is rejected with exit code 2. Evidence, keys, decisions and policies are always filtered by `revision_id ≤ R` and by their revision being `PUBLISHED`, so later writes cannot change a historical answer and M3 plans can pin R. The service then streams target rows in source order in chunks of 500. For each chunk it fetches evidence whose `(key_kind, key_hash)` matches any of the chunk's keys, in one short read transaction, filtered by `revision_id ≤ R` and language pair, then applies the reuse scope, self-exclusion and effective status in Java. It loads, once per lookup, the policy version of every source dataset in force at R (the latest version with `revision_id ≤ R`, or the default) and gives each evidence entry the cap of its own dataset's policy, never the target dataset's. `MatchResolver` (pure domain) picks the tier, groups forms by normalized target, counts support as distinct support units of the form's usable evidence, where a unit is the entry's `EXACT_PATH` key or, when it has none (unresolved and other text-only evidence), its `evidence_id` (as the spec states), gives `CONFLICT` for several forms at `EXACT_PATH`, `CHAPTER_PARENT` or `PARENT` regardless of cap and `HINT` with all forms at `TEXT`, then grants `REUSABLE` only from `NONE`-capped evidence (including `agree-v1` support) and `SUGGESTION` only from `NONE`- or `SUGGESTION`-capped evidence, and orders forms. When a cap lowers the decision the result carries `cappedBy: UPSTREAM_EVIDENCE_POLICY`. The representative text of a form is that of its smallest evidence ID.

Preview reuses the same resolver twice, with the decision applied hypothetically to an in-memory status override. Affected rows are found through the evidence's own keys: for each published snapshot whose dataset the evidence's scope permits and whose source language matches, rows of the default lookup selection that share any key with the evidence. Rows whose result is identical before and after are dropped.

Alternative: SQL-side tier resolution. Rejected; the rules must be unit-testable in the domain and shared by lookup, preview and candidates.

### D6 — Glossary candidates and entries

`gloss-cand-v1`: words are maximal runs of letters, digits and combining marks of the `tm-key-v1`-normalized text, lower-cased with `Locale.ROOT`. N-grams of 1 to `--max-words` words that start and end with a non-stop word; each distinct n-gram counts once per row. Eligible rows of the selected scope are counted in one pass with a `HashMap<String, int[2]>` (frequency, gap frequency). After filtering and ordering, observed forms are computed only for the reported candidates: one pass over usable evidence for the dataset at revision R builds the lower-cased whole-label map and counts the evidence labels that contain each candidate as a word sequence. Source languages other than `en` and `de` use no stop words, and the report says so.

Approval takes the lock, checks for an active entry with the same language pair, `source_term_key`, dataset and `chapter_context_key` (keys use `tm-key-v1`, case-folded with `Locale.ROOT` for terms), and inserts version N+1 and entry `g<N+1>` in one transaction. Retirement inserts version N+1 and a `glossary_retirement` row. `list --version V` shows entries approved at or before V and not retired at or before V.

Alternative: store candidates in a table for review. Rejected; a deterministic report is already reviewable and cannot be mistaken for approved terms.

### D7 — Bundle format and file safety

Lines end with `\n`. The header, records and trailer are compact JSON with a fixed field order written by Jackson; records are sorted by `evidence_id`. The trailer holds the record count and the SHA-256 of every preceding byte. Parsing follows the strict M1 JSONL rules (no BOM, valid UTF-8, no duplicate or unknown fields, exact types). Decision `decided_at` values travel as stored, so a round trip is byte-identical; `bundle_sha256`, revision IDs and evidence policies are local and never exported. Each record carries its literal tag and its `upstream-v1` class, path kind and source scope, and its assessments and decisions ordered by their per-evidence `seq`; import recomputes the class, rejects a mismatch and assigns local `seq` values in bundle order, so re-export reproduces the order. Every record must carry exactly one `tm-evidence-v1` assessment (the codec rejects an empty or incomplete history, and validation re-checks it because `MemoryBundles` is a port). Validation recomputes `tm-evidence-v1` from the record's own source and target text: flags other than `QUARANTINED_SOURCE` must match. When the record's snapshot is local, import also checks path kind, source scope, ancestor texts and that the assessment equals the flags computed for the local row, so `QUARANTINED_SOURCE` matches its quarantine; otherwise `QUARANTINED_SOURCE` is taken as supplied and D12 re-checks it if the snapshot is registered later.

Export reads one revision R. The output must not exist and its parent's real path must not be inside the workspace; the temporary file `.<name>.<random>.tmp` is created with `CREATE_NEW` in the output directory and forced to disk. It is published with `Files.createLink(output, temp)`, which fails with `FileAlreadyExistsException` if any entry appeared at the destination meanwhile, and the temporary name is then deleted. A rename is not used, because POSIX `rename` silently replaces an existing destination even with `ATOMIC_MOVE`. A file system without hard links fails the export with exit code 3 and no fallback. Any failure deletes the temporary file. `--narrow-scope` is applied while writing; scopes are never widened because `ReuseScope.narrow(target)` returns either the narrower scope or "excluded".

Import follows the shared mutation lifecycle (D10): path checks as for a source input → lock → create or migrate the workspace → recovery → fingerprint the bundle (identity, size, modification time) and copy it to a managed file in `tmp/` while hashing → parse and validate the private copy only (header, trailer digest, every record's ID, class, rights–scope consistency, local reconciliation) before writing → stage new records in batches with `source = BUNDLE` decisions → re-fingerprint the original (identity, size, modification time and full digest must equal the first) → publish once → delete the private copy. This mirrors the M1 Synthesis private-copy approach.

Permission integrity: a record's scope must be derivable from its own rights (`DATASET:<own dataset>` unless cross-dataset reuse is `PERMITTED`; otherwise `ANY_DATASET` or one `DATASET:<id>`). When its `snapshot_ref` is published locally, the dataset, row key, native ID, source text, ancestor texts, supplied label, upstream tag and rights must equal the local snapshot's, and the scope must not exceed what the local rights allow; a record for an absent snapshot is counted as unverified provenance. Bundles are trusted local files supplied by the owner: the SHA-256 trailer detects corruption, not forgery, and rights claimed for absent snapshots are taken as supplied. Signatures are deliberately not introduced; the import summary and documentation state this assumption. An existing ID with identical content is skipped; differing immutable content rejects the import; a differing decision history is counted and left alone (D3 keeps local decisions authoritative).

Export omits `INVALIDATED` entries and counts them, so evidence contradicted by a local snapshot never travels with its disputed rights.

Alternative: a SQLite bundle. Rejected for M2; JSONL is diffable, deterministic and already the project's interchange style.

### D8 — CLI

Picocli groups `memory` (`build`, `lookup`, `status`, `evidence {reject, flag, clear}`, `policy {set, list}`, `export`, `import`) and `glossary` (`candidates`, `approve`, `retire`, `list`). A group without a subcommand throws a `ParameterException`, as the root does, so it exits with 2 and prints usage to stderr. Snapshot selection reuses the coverage selection and its diagnostics. `memory lookup --revision <n>` selects the revision (D5). Exit codes are unchanged: 2 for usage, unknown dataset, snapshot, row key, evidence, entry or unknown/unpublished revision; 3 for an export destination that appears during export, a bundle that changes during import, rights–scope inconsistency or disagreement with a local snapshot, and 3 for rejected bundles, locked or missing workspaces. Text renderers print counts, never more than the selected rows; `--jsonl` streams lookup rows and candidates; each lookup row carries its own provenance (snapshot reference, revision read, `tm-key-v1`, `agree-v1`, `upstream-v1`, and `policies`: the policy version in force at R for every source dataset of its forms), and `cappingPolicies` keeps naming the versions that lowered a decision. No non-row records are added to the stream.

### D9 — Evidence policy applied at read time

The cap is applied when evidence is read, not when it is built, so a policy change is one appended row and a new revision: no reimport, rebuild or evidence rewrite, and historical lookups at revision R reproduce exactly. The policy belongs to the dataset that owns the evidence, because that dataset's provenance is what the tag describes; a target dataset cannot raise trust in someone else's evidence, and a bundle cannot carry trust into another workspace. Caps only restrict: `MatchResolver` applies scope, status, quarantine, tier and conflict rules first and the cap last, so `NONE` can never produce `REUSABLE` where those rules forbid it.

Alternative: store the cap on evidence at build time. Rejected; relaxing it after M7 would require rebuilding memory and would make historical lookups unreproducible.

### D10 — Shared mutation lifecycle

One `WorkspaceMutation` helper in `application` runs every mutating command: path checks → acquire `workspace.lock` → create (only `import` and `memory import`) or open → migration integrity check and migrations → recovery → command body → final publish transaction → release. Recovery deletes, in batches, the rows owned by a `STAGING` `dataset_snapshot` and by a `STAGING` `memory_revision`: evidence, context keys, assessments, decisions and invalidations whose own `revision_id` is staging (keys go with evidence of a staging revision). Each delete joins on the owner's staging status, so a published owner can never match, and a staged assessment or decision for published evidence removes only that row. Then managed temporary files. M1's import-only cleanup moves into this helper so `repertory import` also recovers memory staging and every memory or glossary command recovers snapshot staging. A failure after the publish transaction commits (for example while rendering output) exits with code 1 but leaves the published snapshot or revision untouched, because recovery only matches `STAGING`. Decision, policy and glossary commands write a single transaction and need no staging.

### D11 — Tests and fixtures

- Domain unit tests: normalization, keys per path kind, flags (homoglyph, abbreviation, control), upstream classification, policy merging and caps, resolver tiers and decisions, `agree-v1`, support across snapshots, form ordering, status replay, scope narrowing, tokenizer and stop-word edges.
- Synthetic fixtures under `src/test/resources/memory/`: JSONL datasets `mem-a` (`en`, explicit tree with agreement, disagreement and context cases), `mem-b` (`en`, same paths, different dataset), `mem-de` (`de`) and `mem-flat` (`FLAT_PATH`). A memory variant of the Synthesis fixture, separate from the M1 golden fixture, adds supplied labels in chapters 1, 5 and 43, a quarantined row and upstream tags.
- SQLite tests: V002 on a fresh and an M1 workspace, staging invisibility, cleanup after a killed build (separate process, as in M1), batch boundaries with more than 5,000 labels, and append-only behavior (decisions, retirements and imports leave every earlier evidence, decision and entry row byte-identical).
- CLI tests for every scenario in the specs, including byte-identical repeated output, byte-unchanged workspace after read-only commands, round-trip bundles, tampered bundles and export file safety.
- Golden evidence-ID test shared by build, export and import paths; status replay table test; decision-table tests per tier for one and several forms.
- File-safety tests: a destination created between temporary write and publish (injected through a test hook); a bundle rewritten after validation and before publish.
- Lifecycle tests: each mutating command refused under a held lock with the workspace byte-unchanged; snapshot staging recovered by a memory command and memory staging by `import`; a publish followed by an injected failure leaving published data intact.
- The opt-in `SynthesisLocalSnapshotIT` gains the M2 acceptance evidence: evidence counts by status, flag reason and upstream class; lookup decisions and tiers over all default-scope gaps, reconciled so their total equals the snapshot's main-scope gap count (55,318 on the inspected file); memory build and lookup durations measured separately; peak heap; workspace file size; glossary candidate counts; and source integrity (input SHA-256 and snapshot content digest unchanged). It prints counts and timings only and sets no performance thresholds.

### D12 — Snapshot registration reconciles stored evidence

A bundle may be imported before the snapshot its records name is registered; its rights are then taken as supplied (D7). When `repertory import` later registers that snapshot, the local registration becomes authoritative. One reconciliation, `EvidenceReconciliation` in `application.memory`, compares stored evidence with a snapshot row exactly as bundle import does: provenance and context (`evidenceOf` equality), rights equality and scope within the local rights, and the `tm-evidence-v1` assessment equal to the flags computed for the row. It is shared by bundle validation (reject), snapshot registration (invalidate) and build (invalidate).

Snapshot import runs it after staging and validating the snapshot and before publishing it: when evidence names the new reference, it loads the staged rows those entries need, stages one `memory_evidence_invalidation` row per disagreeing, not yet invalidated entry under a `STAGING` memory revision of kind `IMPORT` (the existing kind; the `import` command imports a snapshot, and a CHECK change would require rebuilding a table referenced by enforced foreign keys), and the snapshot's publishing transaction also publishes that revision. Either both become visible or neither does; recovery removes a staged invalidation with its staging revision. When nothing disagrees, the staging revision is discarded and none is appended. `application.importing` reaches this through a port (`EvidenceReconciler`) implemented in `application.memory`, so the existing `memory → importing` dependency is not reversed; production wiring shares the import's locked connection.

Invalidation never edits a row: lookups, preview, status and export at an earlier revision reproduce exactly, and from the invalidating revision on the entry is `INVALIDATED`. An agreeing entry is left as it is; its stored values already equal the local snapshot's.

Alternative: apply the local snapshot's rights at read time. Rejected; a historical lookup would change when a snapshot is registered later, which breaks revision reproducibility (D5, D9). Alternative: refuse to register a snapshot contradicted by stored evidence. Rejected; the snapshot is the authoritative source and append-only evidence could never be removed.

## Risks / Trade-offs

- [Exact keys are brittle to punctuation and case variants] → Accepted for M2; text-tier hints list competing forms, and fuzzy matching is explicitly deferred.
- [Root text as chapter context is a proxy for the chapter] → It matches Synthesis, where roots are chapters, and needs no adapter-specific field; documented.
- [Real Synthesis rights are `UNKNOWN`, so memory never leaves its dataset] → Intended; amendment of rights is a separate future change.
- [Text-tier hints can surface very frequent short labels with many forms] → Reports cap per-row forms at 10 with a count of the rest; JSON keeps all form counts.
- [A hand-edited bundle can claim rights for a snapshot the workspace does not hold] → Trusted-local-bundle assumption, stated in output and docs; records are counted as unverified provenance and rights–scope consistency is still enforced. When the snapshot is registered later, disagreeing entries are invalidated (D12). Signatures are out of scope.
- [Snapshot import now does memory work when bundled evidence names the snapshot] → Only entries with that snapshot reference are read, through the existing `(dataset_id, snapshot_ref)` index; a snapshot no evidence names costs one indexed probe.
- [Hard links are unavailable on some file systems] → Export fails safely with exit code 3 rather than risk replacing a file.
- [Local decisions win over bundled ones, so a rejection made elsewhere may not arrive] → Reported as "differing status" in the import summary so the owner can re-apply it.
- [Candidate extraction holds an n-gram map for the whole scope in memory] → Measured in the opt-in real-snapshot check; the map holds counts only.
- [The default caps allow automatic reuse for only about 56,400 Synthesis labels, so more gaps go to providers] → Intended conservative default; M7 compares capped and uncapped evidence empirically before any policy is relaxed.
- [A tag format other than Synthesis's ends in an unexpected token] → It is `UNRECOGNIZED` and capped at hints until a dataset policy says otherwise.
- [Stop-word lists change candidate output] → Fixed inside `gloss-cand-v1`; any change requires a new rule version.

## Migration Plan

V002 and V003 (the append-only `memory_evidence_invalidation` table; applied scripts are never edited) are applied by the next mutating command (`memory build`, `memory import`, `glossary approve`, `import`). Reading commands on an M1 workspace refuse the pending migration with exit code 3, as M1 specifies, and the message names a mutating command to run. Rollback is restoring the workspace file; snapshots are untouched by V002.
