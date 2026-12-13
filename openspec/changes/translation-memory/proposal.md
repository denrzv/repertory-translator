# Proposal

## Why

Milestone M2 ([issue #8](https://github.com/denrzv/repertory-translator/issues/8), `docs/roadmap.md`) must turn the Russian labels supplied with imported snapshots into reusable, context-aware translation memory before planning (M3) and execution (M5) can avoid paying for work the sources already contain. M1 stores supplied labels verbatim but nothing can reuse them yet: there is no evidence record, no rule for when a match may be reused, no glossary and no way to move memory between workspaces under the source permissions. ADR-004 and ADR-005 fix the policy (separate memory, glossary and cache; reuse restricted by permission and context; origin, match and quality tracked independently), and `docs/translation-memory.md` fixes the match tiers.

## What Changes

- **Memory evidence.** `repertory memory build` records one evidence entry per non-blank supplied label of a published snapshot, in the snapshot's default working scope (Synthesis chapters 2–42) unless `--all-scopes` is given. Each entry keeps its origin, the verbatim source and target text, the literal upstream source tag, its source snapshot and row key, its context keys, its quality state (`IMPORTED_UNVERIFIED`, never human-verified) and its reuse scope, separately. Evidence is deduplicated by origin, snapshot, row key and rule version, so a rebuild is a no-op. Builds stage rows in short batches and publish atomically.
- **Reuse scope from rights.** Evidence may be reused within its own dataset. It may be reused for other datasets only when the source snapshot's cross-dataset reuse right is `PERMITTED`. Source language and target language must match exactly. Rights stay fixed at registration (no amendment command in M2).
- **Automatic flags and manual decisions.** Deterministic flags exclude evidence from automatic reuse: a quarantined source row, a target identical to the source, a target with no Cyrillic letter, a word mixing Cyrillic and Latin letters, and control or replacement characters. `repertory memory evidence reject|flag|clear` records manual decisions with a reason in an append-only history. `--preview` lists the row keys whose lookup outcome would change, without writing.
- **Upstream evidence policy.** Every Synthesis label carries an upstream tag stating how it was obtained (`path`, `parent+text` or `text`). Rule `upstream-v1` classifies the tag, kept separate from the computed match tier and from quality. The evidence policy of the dataset that owns the evidence caps reuse by class; the conservative default allows automatic reuse only for `path`, caps `parent+text` at suggestions and `text`, unrecognized or missing tags at hints. A full-path match never upgrades weak upstream evidence. `repertory memory policy set|list` keeps versioned, append-only policies per dataset; lookups apply the version in force at the revision they read, so caps can be relaxed later without reimport or rebuild. A cap `NONE` only removes the upstream restriction; rights, quarantine, context tiers and conflict checks still apply.
- **Context-tiered matching.** `repertory memory lookup` reports, per selected row, the best match tier (exact path, chapter and parent, parent only, label text), a reuse decision (`REUSABLE`, `SUGGESTION`, `HINT`, `CONFLICT`, `NO_MATCH`), every competing target form with its support, and the evidence IDs it depends on. Only an unambiguous exact-path match, or a chapter-and-parent match that passes the agreement rule `agree-v1`, backed by evidence whose upstream class is uncapped, is `REUSABLE`. Lookup is read-only and deterministic and never writes candidates.
- **Glossary.** `repertory glossary candidates` extracts recurring source terms with frequencies, gap frequencies and the target forms observed in permitted evidence. Candidates are computed reports and never stored as approved terms. `repertory glossary approve|retire|list` manages approved, versioned terminology entries with optional dataset and chapter context, kept in their own tables. No request cache is introduced (M4–M5).
- **Historical lookup.** `memory lookup --revision <n>` reads a published memory revision (default: the latest) with the evidence, decisions and policies in force then, so M3 plans can pin a reproducible memory state. Status replay is deterministic, and a flag never downgrades a rejection.
- **Portable memory.** `repertory memory export` writes a deterministic, versioned JSONL bundle with provenance, literal upstream tags and their classes, rights, statuses and decision history, but no local trust policy, atomically to a new file, and can only narrow reuse scope. `repertory memory import` validates the format version, digest and records, keeps or narrows each entry's scope, never broadens it, and is idempotent: export, import into an empty workspace and export again yield byte-identical bundles. Records carry path kind, source scope and ordered assessment and decision histories. Import validates a private copy and rejects a bundle that changes before publication, context or quarantine flags that disagree with a local snapshot, a record whose scope its rights do not allow, and a record that disagrees with a local snapshot it references. Export never replaces an existing file, even one created during the export. Bundles are trusted local files: the digest detects corruption only and is not proof of authenticity or authorization.
- **Shared mutation lifecycle.** Every workspace-writing command (`import`, memory and glossary writes) uses one lifecycle: path checks, lock, migrations, recovery of abandoned snapshot and memory staging, writes and a final publish. Recovery never touches published snapshots or revisions.
- **Storage.** Migration `V002__translation_memory.sql` adds memory revisions (`BUILD`, `IMPORT`, `DECISION`, `POLICY`), evidence, evidence context keys, evidence decisions, evidence policies, glossary versions and glossary entries; `V003__memory_invalidation.sql` adds append-only evidence invalidations recorded when a later-registered snapshot contradicts bundled evidence. Source tables are untouched.
- **Tests and docs.** The opt-in real-snapshot check reports evidence, lookup and candidate counts, durations, heap, workspace size and source integrity, without performance targets. Offline tests use synthetic JSONL and Synthesis fixtures only, including disagreement, context, cross-source and cross-language cases and round trips. `README.md`, `docs/translation-memory.md` and `docs/database-schema.md` are updated.

### Scope and non-goals

In scope: the four M2 acceptance criteria of issue #8 and `docs/roadmap.md`.

Out of scope, and deferred:
- amending snapshot rights after registration
- fuzzy, semantic or morphological matching, term alignment inside labels, TMX or TBX interchange
- translation units, plans, gap ranking and cost estimates (M3); providers and any network access (M4); candidates, active translations, request cache and execution (M5); quality audit of supplied labels and repair (M6); sidecar export (M8); OOREP (M9)
- evidence from machine-generated candidates, and therefore circular-evidence detection and staleness of candidates (introduced with candidates in M5)
- relaxing the default evidence caps; they are reconsidered with empirical evidence in M7
- Old Symptoms as a default memory scope (it can be included explicitly with `--all-scopes`)

No real dataset, extract, memory bundle or generated translation is committed. CI never requires real data or network access.

### Assumptions

- **Chapter context** is the source text of the row's root ancestor, so it is adapter-independent and works across snapshots. Flat-path rows only have exact-path and text keys; hierarchy is never inferred from punctuation.
- **Match keys** use NFC, trimmed and whitespace-collapsed text, without case folding (`tm-key-v1`). Stored values stay verbatim.
- **Evidence identity** uses the encoding version `tm-evidence-id-v1` and excludes the evidence rule version `tm-evidence-v1`. Automatic flags are stored as assessments per rule version, so a future rule reassesses the same entries and manual rejections stay attached.
- **Support** counts distinct full source paths (or the evidence ID for evidence without a full path), not evidence rows, so repeated snapshots of the same dataset do not inflate agreement.
- **Upstream tags.** The last token of the tag decides the class (`7.0 parent+text` → `PARENT_TEXT`). With the default policy about 56,400 of the 182,355 inspected Synthesis labels can be reused automatically. An upstream tag is never proof of accuracy or human review.
- **A local memory bundle is not redistribution.** It carries the rights of each entry and a warning; sharing it is the owner's responsibility.

## Capabilities

### New Capabilities

- `translation-memory`: evidence records from supplied labels, their identity and deduplication, origin, quality and reuse scope, automatic flags, manual decisions with history and affected-row preview, versioned per-dataset evidence policies, memory revisions and atomic builds.
- `memory-matching`: context keys, the exact-path, chapter-and-parent, parent and text tiers, upstream evidence classes and policy caps, the reuse decisions and agreement rule, permission and language restrictions, dependency reporting and the `memory lookup` report.
- `glossary`: glossary candidate extraction with frequencies and observed forms, and approved, versioned terminology entries kept separate from candidates, memory and any cache.
- `memory-interchange`: the versioned memory bundle format, export with scope narrowing, import with validation and permission checks, provenance and idempotent round trips.

### Modified Capabilities

- `cli-contract`: adds the `memory` (including `policy`) and `glossary` subcommand groups, their help and group-usage behavior, and the JSON and JSONL output contract for them.
- `workspace-storage`: adds the shared mutation lifecycle and unified recovery of snapshot and memory staging, lets `repertory memory import` create a missing workspace, allows `repertory memory export` to write its named output file, and extends bounded short write transactions to memory builds and bundle imports.

## Impact

- **New code**: `domain.memory` (keys, evidence, flags, tiers, agreement, glossary terms and candidate extraction), `application.memory` and `application.glossary` use cases and ports, `adapter.out.sqlite` repositories, a bundle reader and writer in a new outbound adapter, and Picocli commands in `adapter.in.cli`.
- **Schema**: migrations `V002__translation_memory.sql` and `V003__memory_invalidation.sql`; existing workspaces migrate on the next mutating command.
- **Dependencies**: none added.
- **Docs**: `README.md`, `docs/translation-memory.md`, `docs/database-schema.md`, `docs/roadmap.md` (change name).
