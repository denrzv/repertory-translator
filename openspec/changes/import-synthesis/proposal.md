# Proposal

## Why

Milestone M1 ([issue #2](https://github.com/denrzv/repertory-translator/issues/2), `docs/roadmap.md`) needs a verifiable import of source rubrics before any memory, planning or translation work can start (M2–M8 all read imported rows). M0 delivered only an offline CLI skeleton. There is no workspace, no source adapter and no way to measure existing Russian coverage. Discovery for Synthesis is complete (`docs/discovery/synthesis.md`), so the input contract and the expected anomalies are known.

## What Changes

- Add a local **SQLite workspace** with versioned, checksummed SQL migrations. Foreign keys are on, and writes use short transactions. M1 adds only the tables it needs: datasets, snapshots, source rubrics, derived rubric paths, chapters, remedy links, auxiliary reference records and import anomalies.
- **Register immutable snapshots.** Each import records a SHA-256 of the input file, its size, adapter ID and version, structure kind, source language, optional edition and license evidence, and a source schema fingerprint. It also records three separate rights decisions: external processing, cross-dataset reuse and redistribution. Unknown rights default to local-only use. Re-importing an identical input is an idempotent no-op. A changed input becomes a new snapshot and never overwrites an existing one.
- **Synthesis SQLite adapter.** It reads an allowlisted set of base tables through a read-only connection, after an integrity check. It fails on schema drift, invalid UTF-8 or a source file that changes during import. It preserves every rubric row verbatim, including the supplied RU label, comment and source tag. It keeps native IDs as source values and uses a snapshot-scoped physical row key with a path digest. Remedy links keep every row with its grade, author code and flags, and are never deduplicated. Remedy, author, note and image records are kept as untranslatable verbatim references.
- **Synthetic JSONL adapter.** It reads explicit-parent trees and flat full-path rows from a strict UTF-8 JSONL contract, based on the existing `examples/rubrics.jsonl`.
- **Graph validation for every adapter.** Hard errors reject the whole import with nothing left visible: malformed records, invalid encoding, duplicate row keys, cycles and schema drift. Quarantined anomalies keep every row and are reported: duplicate native IDs, ambiguous or missing parent and reference links, parents outside the dataset scope, and level or chapter mismatches.
- **Coverage report.** It reports label coverage and full-path coverage separately. Main chapters 2–42 form the default scope, and every other chapter, including Old Symptoms and Personal, is reported as its own scope. The report includes gap code points and unresolved paths.
- **CLI.** Adds `repertory import` (adapters `synthesis` and `jsonl`) and `repertory coverage`. Both take `--workspace` (default `./workspace`) and print a human-readable summary, or one JSON document with `--json`. Adds a new stable exit code, 3, for rejected input or workspace data.
- **Tests and docs.** Tests are deterministic and use only synthetic fixtures, with stable counts and content digests. An opt-in local test checks a real snapshot against the discovery expectations and never runs in CI. The README, `docs/database-schema.md` and `docs/datasets.md` are updated.

### Scope and non-goals

In scope: only the M1 acceptance criteria from issue #2 and `docs/roadmap.md`.

Out of scope, and deferred:
- translation memory, glossary, evidence reuse and changing rights after registration (M2)
- planning, selectors, gap ranking and cost estimates (M3)
- providers and any network access (M4), execution and budget (M5), quality audit of supplied RU (M6), benchmark and pilot (M7), sidecar export (M8)
- the OOREP adapter (M9). The flat-path model is exercised only through synthetic JSONL.
- translating or normalizing any text, inferring corrections, or merging duplicate rows

No real dataset, private extract or generated translation is committed. CI never requires real data.

### Assumptions recorded for review

- **Synthesis schema contract.** Discovery records the columns of `rubric` only. The design states an allowlisted contract for `rubric`, `rubric_remedy`, `chapter`, `remedy`, `author`, `note` and `rubric_image` with assumed key columns. The owner confirms or corrects it with a schema-only check (`sqlite3 <file> .schema`, no row content) before apply (tasks group 0).
- **Main scope.** "Chapters 2–42" means `chapter_id` values 2 to 42. Every other chapter is reported by its native ID and display name, not by a hard-coded name.

## Capabilities

### New Capabilities

- `workspace-storage`: the local SQLite workspace, its location and versioned migrations, connection settings, atomic visibility of imports and protection of the input files.
- `dataset-registry`: datasets and immutable snapshots, their checksums and metadata, separate rights decisions and idempotent registration.
- `source-graph-validation`: adapter-independent rules for row keys, encoding, parent resolution within the dataset scope, cycles, levels and chapters, plus the split between rejected input and quarantined anomalies.
- `synthesis-source-adapter`: the read-only Synthesis SQLite contract, verbatim row preservation, remedy links and references, and duplicate native ID handling.
- `jsonl-source-adapter`: the strict synthetic JSONL contract for explicit-parent and flat-path input.
- `coverage-reporting`: label and full-path coverage by scope, with main chapters 2–42 as the default.

### Modified Capabilities

- `cli-contract`: adds exit code 3 for rejected input or workspace data, and the `import` and `coverage` subcommands, with optional JSON output on stdout and diagnostics on stderr. Offline startup now also covers subcommand help.

## Impact

- **New code**:
  - domain source model and graph validation in `domain`
  - import and coverage use cases and their ports in `application`
  - `adapter.in.source.synthesis` and `adapter.in.source.jsonl`
  - `adapter.out.sqlite` (workspace, migrations, repositories)
  - new subcommands in `adapter.in.cli`, wired in `bootstrap`
- **Resources**: `src/main/resources/db/migration/V001__source_import.sql`.
- **Tests**: synthetic fixtures under `src/test/resources/fixtures/` (JSONL files and a SQL script that builds a Synthesis-shaped database at test time), unit, integration and packaged-JAR tests, plus an opt-in real-snapshot test.
- **Dependencies** (production): `org.xerial:sqlite-jdbc` 3.54.1.0 and `tools.jackson.core:jackson-databind` 3.3.0. Both are pinned, convergence is checked, and they are re-verified on JDK 25 at apply. SQLite JDBC loads a native library, so the packaged JAR and the test JVMs enable native access (design D9).
- **Docs**: `README.md` (commands, exit code 3, workspace and data safety), `docs/database-schema.md` (M1 tables as delivered), `docs/datasets.md` (adapter contracts). `.gitignore` already excludes `workspace/` and SQLite files, so it is unchanged.
- **Systems**: none new. CI stays credential-free and network-isolated on Linux.
- **Branch**: `planning/import-synthesis`. Implementation continues on the same branch after approval.
