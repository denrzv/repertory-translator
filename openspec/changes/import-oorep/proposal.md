# Proposal

## Why

Issue #10 (M9, owner-approved on 2026-12-15, starting with Publicum). The owner's macOS app `resonance` bundles an OOREP SQLite projection. It identifies rubrics by `(abbrev, id)` and is the intended consumer of Russian localizations. The translator cannot read that projection today, so Publicum cannot be planned, run or exported. Discovery (`docs/discovery/oorep.md`) already validated this projection against the pinned upstream dump. The local file matches every recorded Publicum count.

## What Changes

- New import adapter: `repertory import --adapter oorep --dataset <abbrev> --input repertory.sqlite`.
  - **Reading:** a private read-only, immutable copy, the same handling as the `synthesis` adapter, and an allowlisted schema. FTS, materia medica and statistics tables are never read, and upstream SQL is never executed.
  - **Selection:** the dataset ID selects the repertory by `info.abbrev`, so a snapshot reference starts with the abbrev.
  - **Rows:** each rubric's complete `fullpath` becomes one `FLAT_PATH` row, verbatim and never split. Rows keep the typed native `id` (zero included) and their chapter ID.
  - **Links and references:** remedy links are kept verbatim, including repeated rows. Orphan links are quarantined as `MISSING_REFERENCE`. Remedy, `info` and `metadata` rows are kept as untranslatable references.
- An opt-in local check confirms the discovery counts for Publicum on the owner's file, including repeated and orphan links. Default builds use synthetic fixtures only.
- An end-to-end synthetic flow covers import, coverage, plan by `--chapter`, mock run and export, using the existing pipeline unchanged.
- Out of scope:
  - Kent DE acceptance (the adapter is not limited to Publicum, but only Publicum is verified) and Boericke prose.
  - Cross-source alignment, inferred hierarchy and a SQLite localization export. Resonance is now the concrete consumer, so the export comes as a separate follow-up change that revisits ADR-002.
  - Live provider calls.

## Capabilities

### New Capabilities

- `oorep-source-adapter`: read-only import of one OOREP repertory from the SQLite projection as a flat-path snapshot.

### Modified Capabilities

- `cli-contract`: the "Import command" requirement adds `oorep` to the accepted adapters.

## Impact

- Code: a new `adapter.in.source.oorep` package; small sharing of the SQLite table-reading helpers with `synthesis`; adapter registration in bootstrap and the import CLI. No schema migration, dependency or new option.
- Tests: synthetic SQLite fixtures built in tests, an import CLI test, a synthetic end-to-end pipeline test, and the opt-in `OorepLocalSnapshotIT`.
- Docs: `docs/datasets.md` (adapter contract), README import section, roadmap M9 status.
- Data safety: real OOREP rows never enter Git, tests, logs or external services. Rights stay explicit `--rights` decisions; the GPL v3 metadata grants nothing automatically.
- Refs #10.
