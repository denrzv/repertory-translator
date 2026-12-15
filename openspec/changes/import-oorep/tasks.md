# Tasks

## 1. OOREP adapter (prerequisite: none)

- [ ] 1.1 Move `SchemaVerifier` and `TableReader` into the shared `adapter.in.source` package, parameterized by contract, without changing Synthesis behavior (design decision 6). Verify: the existing Synthesis adapter, import and ArchUnit tests pass unchanged.
- [ ] 1.2 Add the `oorep` adapter: contract `oorep-schema-v1`, read-only copy handling, selection by dataset ID, flat rows, row checks, links and references (spec requirements 1–7; design decisions 1–5 and 7). Register it in bootstrap and in the import `--adapter` choices. Verify: unit and CLI tests on synthetic SQLite fixtures built in tests cover every scenario of `oorep-source-adapter` and the cli-contract "OOREP adapter accepted" scenario. The fixtures cover two repertories, unread FTS/materia/stat tables, schema drift, a sidecar, an unknown repertory, a blank path, a zero ID, a repeated path, a repeated native ID, orphan and repeated links, and `chapterid` `-1`.

## 2. Pipeline and local check (prerequisite: group 1)

- [ ] 2.1 Add a synthetic end-to-end CLI test: import an OOREP fixture, then coverage, `plan create --chapter`, a mock `run start` and `run export`. Verify: the export rows carry `snapshotRef` `publicum:oorep:1:…` and integer `nativeId` values, and the workspace and the source file are unchanged.
- [ ] 2.2 Add the opt-in `OorepLocalSnapshotIT`, enabled by `-Drepertory.oorep.snapshot=<file>` and skipped by default, which prints counts only. Verify: `./mvnw verify` skips it. The supervisor runs it locally on the owner's projection, and it confirms the "Opt-in check on Publicum" counts.

## 3. Documentation and verification (prerequisite: groups 1–2)

- [ ] 3.1 Document the adapter contract in `docs/datasets.md`, the import example in README and the M9 status in the roadmap. Verify: the documented synthetic import commands run as written.
- [ ] 3.2 Run full verification. Verify: `./mvnw -B -ntp clean verify` passes, `openspec validate import-oorep --strict` and `openspec validate --all --strict` pass, and `gitleaks git --redact .` and `git diff --check` are clean. No real OOREP data is tracked.

## Workflow follow-up

- Draft PR with `Refs #10`, then Codex review at the exact HEAD SHA, then owner acceptance. After that, archive the change, sync the specs and merge with owner approval.
- Follow-up change: a SQLite localization export designed against resonance, revisiting ADR-002.
