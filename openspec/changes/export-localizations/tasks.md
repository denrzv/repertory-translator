# Tasks

## 1. Export rows (prerequisite: none)

- [ ] 1.1 Add `format` and typed `nativeId` to export rows through the indexed `source_rubric` join in the existing candidate query (design decisions 1–2; "Run export row format and source identity"). Verify: writer and review unit tests cover an integer ID, a string ID, a shared native ID on distinct row keys and a missing source row; `RunCliTest` and `CliJarIT` export assertions are updated.

## 2. Readback (prerequisite: group 1)

- [ ] 2.1 Add a synthetic readback test for "Run export readback": a mock run with partial coverage, exported with `--json`. Re-read the file and check SHA-256 against `sha256`, line count against `exported`, unique keys equal to the successful plan rows, one `snapshotRef`, and identical bytes on a second export to a new path. Verify: the test passes and the workspace stays byte-for-byte unchanged.

## 3. Documentation and verification (prerequisite: groups 1–2)

- [ ] 3.1 Amend ADR-002 and align README, AGENTS.md, PRD FR-12, the roadmap M8 entry, `docs/database-schema.md` "M8 export" and the `openspec/config.yaml` context. Add the consumer contract to `docs/execution.md` (design decision 4). Verify: `rg -n "SQLite (localization|sidecar)|JSONL and SQLite" README.md AGENTS.md docs openspec/config.yaml` shows no unconditional SQLite export claim, and the packaged-JAR example in `docs/execution.md` runs as written.
- [ ] 3.2 Run full verification. Verify: `./mvnw -B -ntp clean verify` passes, `openspec validate export-localizations --strict` and `openspec validate --all --strict` pass, and `gitleaks git --redact .` and `git diff --check` are clean.

## Workflow follow-up

- Draft PR with `Refs #7`, then Codex review at the exact HEAD SHA, then owner acceptance.
- Archive the change, sync `cli-contract`, re-verify, and merge only with owner approval.
