# Tasks

## 1. Domain: keys, evidence, flags and matching

- [ ] 1.1 Add `domain.memory.MatchText` (`tm-key-v1`) and `ContextKeys` with `KeyKind` per design D2, including the `TREE`/`FLAT` structure marker and the root none-parent marker. Verify with unit tests: decomposed and precomposed `Café` give one key; `Café  restless` equals `Café restless`; `Morning` ≠ `morning`; a `RESOLVED` row has four keys, a `FLAT` row two, an `UNRESOLVED` row one; a flat `Sleep` and a tree root `Sleep` share only `TEXT`; `en` and `de` keys differ for identical texts.
- [ ] 1.2 Add `Evidence`, `EvidenceId` (`tm-evidence-v1`), `ReuseScope` (`ANY_DATASET`, `DATASET:<id>`, `permits`, `narrow`), `EvidenceStatus` and status replay over decisions (design D3). Verify with unit tests: deterministic IDs that change with any identity field; scope derivation from each rights value; `narrow` never returns a broader scope; replay of `REJECT`, `FLAG`, `CLEAR` sequences including clear-after-auto-flag.
- [ ] 1.3 Implement `EvidenceFlagger` per design D4. Verify with unit tests for every flag scenario in `specs/translation-memory/spec.md`: `Sleep`/`Sleep` (two reasons), Latin `o` inside `сон`, `утром, a.m.` not flagged, a tab and U+FFFD, quarantined source; reasons sorted by name.
- [ ] 1.4 Add `UpstreamClass` (`upstream-v1`), `PolicyCap` and `EvidencePolicy` with the `upstream-default-v1` caps and merging of a partial update onto the current or default caps (design D3, D9). Verify with unit tests: `7.0 parent+text`, `PATH`, ` text `, `7.0 manual` and null/blank tags; default caps; an update that sets only `TEXT` keeps a previous `MISSING` override; invalid cap names rejected.
- [ ] 1.5 Implement `MatchResolver` with `agree-v1` and policy caps per design D5 and D9: tier choice, usable-evidence filtering (scope, language, self, status), form grouping, support as distinct exact-path keys, ordering, representative text and decisions `REUSABLE`, `SUGGESTION`, `HINT`, `CONFLICT`, `NO_MATCH`, `QUARANTINED`. Verify with unit tests for every scenario in `specs/memory-matching/spec.md` that does not need storage, including repeated snapshots giving support 1, excluded evidence blocking agreement, a `text`-tagged exact path giving `HINT` with `cappedBy`, `parent+text` giving `SUGGESTION`, one `path` plus one `text` entry giving `REUSABLE`, weak disagreeing evidence giving `CONFLICT`, `agree-v1` counting only `NONE`-capped support, and all-`NONE` caps never overriding scope, status, quarantine, tier or conflict.
- [ ] 1.6 Run `./mvnw -B test -Dtest='ArchitectureTest,ArchitectureRulesNonVacuityTest'` and verify that `domain.memory` depends only on allowed Java packages.

## 2. Storage

- [ ] 2.1 Add `V002__translation_memory.sql` and its index entry with the tables (including `memory_evidence_policy`), keys, foreign keys, CHECK constraints and indexes of design D3. Verify with tests that apply V001+V002 to a fresh database and V002 to an M1 workspace with a published snapshot (`PRAGMA foreign_key_check` empty, snapshot content digest unchanged), and that a reading command on an unmigrated M1 workspace exits 3 naming a mutating command.
- [ ] 2.2 Implement the SQLite `MemoryStore` and `MemoryQueries`: staging revision, batched evidence and key inserts (5,000 per transaction), publish, staging cleanup, decision append, revision-bounded reads of evidence by key and of decisions, and status counts. Verify with tests: a build of more than 5,000 labels commits several transactions and is invisible until publish; reads ignore `STAGING`; reads at revision R ignore later decisions; earlier evidence and decision rows stay byte-identical after later writes.
- [ ] 2.3 Implement `SnapshotRowSource` (rows in source order with ancestor texts, path kind, eligibility, scope and supplied label). Verify with tests on the Synthesis fixture: ancestor texts follow `ancestors_json`; unresolved rows have none; only published snapshots are read.

## 3. Memory build, status and decisions

- [ ] 3.1 Add a memory variant of the synthetic Synthesis fixture (built by `SynthesisFixture`, leaving the M1 fixture and its golden counts and digests unchanged) with supplied labels in chapters 1, 5 and 43, a quarantined labeled row, a blank (no-break space) label and upstream tags; add JSONL fixtures `mem-a`, `mem-b`, `mem-de` and `mem-flat` under `src/test/resources/memory/` (design D10), with `textRuSource` tags covering `path`, `parent+text`, `text`, an unrecognized tag and untagged labels. Keep all content synthetic. Verify with `./mvnw -B test` that the M1 golden tests pass unchanged and the new fixtures import with the expected counts.
- [ ] 3.2 Implement `BuildMemoryService` per design D4 (lock, migrate, cleanup, scope selection, idempotent skip, no revision when nothing is added). Verify with tests for every scenario of the `Memory build command`, `Evidence from supplied labels`, `Evidence content and provenance`, `Evidence identity and idempotent builds`, `Reuse scope from snapshot rights`, `Automatic evidence flags` and `Memory revisions` requirements.
- [ ] 3.3 Implement `EvidenceDecisionService` with `--preview` (design D5) and `MemoryStatusService`. Verify with tests for `Manual evidence decisions`, `Affected-row preview` (byte-unchanged workspace on preview) and `Memory status report`.
- [ ] 3.4 Implement `EvidencePolicyService` and `memory policy set|list` storage (lock, merge onto current or default caps, append version and revision). Verify with tests for `Evidence policy command` and `Policy changes need no rebuild` (evidence rows byte-identical after a policy change), and that build and status summaries count evidence per upstream class.
- [ ] 3.5 Add a separate-process test that kills a build after its first committed batch and checks that lookup ignores the staged rows and the next build removes them; and a test that a build fails with exit code 3 while another process holds the lock.
- [ ] 3.6 Add a test that memory build, decisions, policy changes and bundle import leave every snapshot's content digest and `repertory coverage --json` output byte-identical (`Source data untouched`).

## 4. Lookup

- [ ] 4.1 Implement `LookupService` per design D5 (revision pinned once, chunks of 500, one short read transaction per chunk, source order, row selection by `--rows`, `--all-scopes`, `--row`). Verify with fixture tests for every scenario in `specs/memory-matching/spec.md`, including cross-dataset with and without permission, `de` versus `en`, self-exclusion, quarantined rows, the dependents-only change after a rejection, the owning dataset's policy applying to cross-dataset evidence, a lookup at an earlier revision using the policy version in force then, and the report stating `upstream-v1` and the policy versions applied.
- [ ] 4.2 Verify determinism: the same `--jsonl` lookup twice gives byte-identical output, and the workspace database is byte-for-byte unchanged afterwards.

## 5. Glossary

- [ ] 5.1 Implement `TermTokenizer`, `StopWords` (`en`, `de`) and `CandidateExtractor` (`gloss-cand-v1`, design D6). Verify with unit tests for `Frequencies over rows`, `Stop words at the edges`, quarantined rows, digits and combining marks, and ordering.
- [ ] 5.2 Implement `GlossaryCandidateService` with observed forms (support in total and per upstream class) and containing-evidence counts. Verify with tests for `Observed target forms`, `Candidate ordering and limit` and the read-only scenario.
- [ ] 5.3 Implement `GlossaryService` and the SQLite `GlossaryStore` (approve, retire, list by version, duplicate active check). Verify with tests for `Approved glossary entries`, `Glossary versions are append-only` and `Glossary separate from memory and cache` (no evidence change on approval; approved term gives `NO_MATCH`; no cache table in the schema).

## 6. Memory interchange

- [ ] 6.1 Add the `adapter.out.bundle` writer and strict reader per design D7 (header, sorted records, trailer digest, strict parsing) and the atomic output file. Verify with unit tests: byte-identical double export; trailer digest; rejection of BOM, duplicate and unknown fields, wrong types, unknown format or rule version, count and digest mismatch, a record whose ID does not match its content, a non-`SUPPLIED_LABEL` origin, and an upstream class that does not match its tag.
- [ ] 6.2 Implement `ExportMemoryService` (`--source-dataset`, `--narrow-scope`, rights notice, refusal of an existing output or an output inside the workspace, cleanup on failure). Verify with tests for every export scenario in `specs/memory-interchange/spec.md` and `Export writes only its output` in the workspace-storage delta.
- [ ] 6.3 Implement `ImportMemoryService` (path checks, lock, workspace creation, full validation before writing, staged batches, skip identical, reject differing content, keep local decisions, `--narrow-scope`). Verify with tests for every import scenario, `Memory import creates the workspace`, the round trip from two datasets with flags, a rejection and narrowed scopes giving byte-identical bundles, and `Local trust policies are not transferred` (no policy in the bundle; imported untagged evidence capped at `HINT` in the new workspace).

## 7. CLI and documentation

- [ ] 7.1 Add the `memory` and `glossary` Picocli groups and subcommands per design D8 with text, `--json` and `--jsonl` renderers and the lookup accuracy notice. Verify with `CliCommandsTest`/`CliContractTest` cases for every scenario in the `cli-contract` delta, `--json` with `--jsonl` exiting 2, and help creating nothing; extend `CliJarIT` with a packaged `memory build` and `memory lookup --json` run on the fixture.
- [ ] 7.2 Update `README.md` (memory and glossary commands, rights and bundle notice), `docs/translation-memory.md` (keys, tiers, `agree-v1`, upstream classes and evidence policies, flags, status replay, bundle format), `docs/database-schema.md` (M2 tables as delivered, replacing the planned `translation_memory` table) and `docs/roadmap.md` (change name `translation-memory`). Verify by review against the specs and design.
- [ ] 7.3 Extend the opt-in `SynthesisLocalSnapshotIT` with a memory build (counts per upstream class), a lookup summary and a candidate report on the real snapshot, printing only counts, duration and peak heap; confirm it is skipped without the property. If the owner runs it, record the counts in the PR, never row content.

## 8. Final verification

- [ ] 8.1 Run `openspec validate translation-memory --strict` and `./mvnw -B verify`; record the commands and results. Run `gitleaks git --redact .` and confirm no real data, bundles or workspaces are tracked (`git status --short`, `git ls-files | grep -E '\.(sqlite|db)$'` lists only synthetic fixtures if any).

## Workflow follow-up

- Push the branch, open a draft pull request referencing #8, and record the CI run results.
- Request independent read-only review; resolve findings on the same branch.
- After owner approval, archive the change, sync specs, rerun `openspec validate --all --strict` and `./mvnw -B verify`, and commit on the PR branch.
