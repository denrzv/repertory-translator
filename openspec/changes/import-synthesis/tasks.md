# Tasks

## 0. Confirm the Synthesis input contract (owner, before apply)

- [ ] 0.1 The owner runs `sqlite3 <local-synthesis-file> .schema` locally and shares only the `CREATE TABLE` statements for `rubric`, `chapter`, `rubric_remedy`, `remedy`, `author`, `note` and `rubric_image` (no row content). Confirm whether `rubric` is a rowid table and whether `-wal`/`-journal` files exist beside the file. Verify by recording the confirmed column lists in design D4, replacing the "assumed" rows. If any name differs from the specs (`rubric_remedy` grade, author or flags columns, `chapter` display names), update the affected spec scenarios and rerun `openspec validate import-synthesis --strict`.

## 1. Dependencies and native access

- [ ] 1.1 Add `org.xerial:sqlite-jdbc` 3.54.1.0 and `tools.jackson.core:jackson-databind` 3.3.0 to `pom.xml` with pinned version properties. Pin `jackson-annotations` in `dependencyManagement` if convergence requires it. Verify with `./mvnw -B validate` (enforcer convergence passes) and `./mvnw -B dependency:tree` (no unexpected transitive artifacts).
- [ ] 1.2 Configure native access per design D9: `Enable-Native-Access: ALL-UNNAMED` in the shade manifest transformer, and `--enable-native-access=ALL-UNNAMED` in the Surefire and Failsafe `argLine`. Forward the `repertory.synthesis.snapshot` system property to Failsafe. Verify with `./mvnw -B verify`: all existing tests, including `CliJarIT`'s empty-stderr checks, still pass.

## 2. Domain model and graph validation

- [ ] 2.1 Add the `domain.source` value records from design D2 (`DatasetId` with pattern validation, `SnapshotRef` formatting, `RowKey`, `NativeId`, `StructureKind`, `RightsDecision`, `Rights` with `UNKNOWN` defaults, `SourceRubric`, `SuppliedLocalization`, `RemedyLink`, `ReferenceRecord`, `ChapterRecord`). Verify with unit tests for dataset ID acceptance and rejection, snapshot reference format, and the rights default and parsing (`external-processing=permitted`, rejection of `resale=yes`).
- [ ] 2.2 Add `domain.coverage.Text` (blank means null or all Unicode `White_Space`, plus a code-point count) and `PathDigest` (length-prefixed SHA-256, design D7). Verify with unit tests: three spaces and a no-break space are blank; `A𝔄` counts 2 code points; path digests are stable and separator-safe (`["a","bc"]` ≠ `["ab","c"]`).
- [ ] 2.3 Implement `GraphValidator` per design D8: duplicate row keys and cycles as hard errors; `MISSING_PARENT`, `AMBIGUOUS_PARENT`, `PARENT_OUT_OF_SCOPE`, `LEVEL_MISMATCH`, `CHAPTER_MISMATCH` and `DUPLICATE_NATIVE_ID` anomalies; derived `RESOLVED`, `UNRESOLVED` and `FLAT` paths; and remedy link resolution with `AMBIGUOUS_REFERENCE`, `MISSING_REFERENCE` and `GRADE_OUT_OF_RANGE`. Verify with unit tests for every scenario in `specs/source-graph-validation/spec.md`, including a self-parent cycle, a 10,000-deep chain (no stack overflow) and a deterministic anomaly order.
- [ ] 2.4 Implement `CoverageCalculator` per design D11, with scope ordering (`MAIN`, then `CHAPTER:<id>` ascending, then the total, or `ALL` for other snapshots), label coverage, complete paths, unresolved paths and remedy-linked counts. Verify with unit tests for every scenario in `specs/coverage-reporting/spec.md` that does not need the CLI.
- [ ] 2.5 Run `./mvnw -B test -Dtest='ArchitectureTest,ArchitectureRulesNonVacuityTest'` and verify that the domain still depends only on the allowed Java packages.

## 3. Workspace store and migrations

- [ ] 3.1 Add `src/main/resources/db/migration/V001__source_import.sql` and a bundled migration index, with the tables, keys, composite foreign keys, CHECK constraints and indexes from design D5. Verify with a test that applies V001 to a fresh database and checks `PRAGMA foreign_key_check` and the table list.
- [ ] 3.2 Implement `adapter.out.sqlite.SqliteWorkspace`: create versus open-existing, the connection pragmas, the migration runner (checksum and unknown-version checks before any write; read-only commands refuse pending migrations), and removal of leftover `tmp/` copies. Verify with tests for each `specs/workspace-storage/spec.md` migration scenario, including the byte-for-byte unchanged file on rejection, the orphan-row constraint violation, and no file created when opening a missing workspace.
- [ ] 3.3 Implement `SqliteSnapshotStore`: a staging snapshot row, batched inserts (5,000 per transaction), batched cleanup of `STAGING` snapshots and a single-transaction publish. Implement `SqliteSnapshotQueries`: snapshot lookup by dataset and reference, and the coverage row stream. Verify with tests: a 12,000-row staging produces more than one commit and stays invisible until publish; a leftover `STAGING` snapshot is removed by the next import; queries never return `STAGING` data.

## 4. Import use case

- [ ] 4.1 Implement `application.importing`: the `SourceReader` and `SourceReaders` ports, `InputFingerprinter` with its SHA-256 default, the typed failures (`InvalidRequest`, `InputRejected`, `WorkspaceRejected`) and `ImportSnapshotService` with the pipeline of design D3, including idempotent re-registration, the metadata-mismatch rejection and the content digest (D7). Verify with tests that use an in-memory fake reader and the real SQLite store: an identical re-import reports `ALREADY_REGISTERED`; changed rights give `InvalidRequest`; a fingerprinter returning a different post-read digest causes rejection with nothing published; a workspace aliasing the input through a symbolic link is refused; the stored file name has no directory part.

## 5. JSONL adapter

- [ ] 5.1 Implement `adapter.in.source` strict UTF-8 helpers and `adapter.in.source.jsonl.JsonlSourceReader` per design D6. Add fixtures under `src/test/resources/fixtures/jsonl/` for the valid tree, flat rows, multi-dataset input and each error case. Verify with tests for every scenario in `specs/jsonl-source-adapter/spec.md`: `examples/rubrics.jsonl` imports `synthetic-tree` with 3 rows and 6 other records; the BOM, unpaired-surrogate, duplicate-key, unknown-field, wrong-type, blank-line and mixed-structure cases all fail with the line named and no label text in the message.
- [ ] 5.2 Record golden counts and content digests for the JSONL fixtures in `src/test/resources/fixtures/README.md` and assert them in tests. Verify by running the tests twice and in a fresh clone path: digests are identical.

## 6. Synthesis adapter

- [ ] 6.1 Add `src/test/resources/fixtures/synthesis/base.sql` and the patch scripts from design D12, with a test helper that builds the fixture database in a `@TempDir`. Verify that the helper builds a database whose `PRAGMA integrity_check` is `ok`.
- [ ] 6.2 Implement `adapter.in.source.synthesis.SynthesisSourceReader` per design D4, using the confirmed contract from task 0.1: sidecar rejection, a hashed private copy, a read-only immutable open, the encoding and quick-check checks, exact column-set matching, typed and blob-decoded reads in rowid order, scopes, chapters, links, reference records, and copy deletion in `finally`. Verify with tests for every scenario in `specs/synthesis-source-adapter/spec.md` except the opt-in one, including that the input's directory contains no new files and that the original's digest, size and modification time are unchanged.
- [ ] 6.3 Record golden counts (rubrics, links, references, anomalies by type) and the content digest of the Synthesis fixture in `src/test/resources/fixtures/README.md` and assert them. Verify that the digest is identical across two builds of the fixture database.
- [ ] 6.4 Add `SynthesisLocalSnapshotIT`, enabled only by `-Drepertory.synthesis.snapshot=<path>`, which asserts the discovery counts listed in the spec scenario and prints only counts and digests. Document how to run it in `docs/datasets.md`. Verify that `./mvnw -B verify` reports it as skipped. If the owner has a local snapshot, run it once and record the result (counts and duration only) in the review summary. Otherwise record "not run: no local snapshot".

## 7. CLI commands

- [ ] 7.1 Add `ExitCodes.DATA_REJECTED = 3` and the exception-to-exit-code mapping from design D10, keeping one-line diagnostics through the redacting channel. Verify with `CliContractTest` cases: `InputRejected` gives exit 3, `InvalidRequest` gives exit 2, other exceptions still give exit 1 with the type only, and stdout is empty on every failure.
- [ ] 7.2 Add the `ImportCommand` and `CoverageCommand` subcommands with the options from `specs/cli-contract/spec.md`, text and JSON renderers, and bootstrap wiring through a Picocli `IFactory` with lazy SQLite driver loading. Verify with in-process tests for every scenario in the `cli-contract` delta and the CLI-level scenarios of `dataset-registry`, `workspace-storage` and `coverage-reporting`, including the ambiguous `--dataset` selection listing references, byte-identical `coverage --json` output twice, and an unchanged workspace file after coverage.
- [ ] 7.3 Extend `CliJarIT`: import `examples/rubrics.jsonl` and the generated Synthesis fixture through `java -jar` in a scrubbed environment, then run `coverage --json`. Assert exit codes, JSON fields, empty stderr (no native-access warning), and that `import --help` and `coverage --help` create no files. Verify with `./mvnw -B verify`.

## 8. Documentation

- [ ] 8.1 Update `README.md`: status line, `import` and `coverage` usage examples with the synthetic example file, exit code 3 in the exit-code table, workspace location and contents (never commit it), rights defaults, and data-safety notes (the input is never opened by SQLite in place; label text is never printed in diagnostics). Verify that the documented commands run as written against `examples/rubrics.jsonl` in a temporary directory.
- [ ] 8.2 Update `docs/database-schema.md` with the M1 tables as delivered (from V001), and `docs/datasets.md` with the Synthesis and JSONL adapter contracts (row locator, graph checks, schema contract, versions), as ADR-003 requires. Verify that the table names in the doc match `V001__source_import.sql`.

## 9. Final verification

- [ ] 9.1 Run `./mvnw -B clean verify` locally on JDK 25 and record the command, test counts and result. Run `openspec validate import-synthesis --strict` and `gitleaks git --redact .`, and record both results.
- [ ] 9.2 Push the branch, open a draft pull request that references #2, and record the CI run URL and per-job results (Linux, macOS, network-isolated Linux, secret scan) in the pull request description.

## Workflow follow-up

- Independent read-only review of the diff and artifacts against issue #2, M1 and AGENTS.md by the second agent.
- After owner approval: archive `import-synthesis`, sync the delta specs into `openspec/specs/`, run `openspec validate --all --strict` and `./mvnw verify`, then commit and push on the same branch.
