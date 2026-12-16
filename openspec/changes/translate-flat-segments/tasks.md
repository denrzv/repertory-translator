# Tasks

## 1. Planning (prerequisite: none)

- [x] 1.1 Add `--flat-strategy path|segments`, the prefix index, parent derivation, segment units as `TREE_LABEL` with the parent path as ancestor, the `flatParentRowKey` item field and the `tp-flat-seg-v1` rule (design decisions 1–3; "Segment strategy for flat paths" and "Translation units and context hashes"). Verify: planning tests cover every scenario. A golden test shows default plan digests and reports are unchanged, and `plan show --jsonl` prints the new fields only for `segments` plans.
- [x] 1.3 Never reuse or hint whole-path memory for segment rows with a parent (design decision 6; "No whole-path memory reuse for segment units"). Verify: a regression test with populated memory covers the scenario, including a mock-run `targetPath` that contains the parent rendering once.

## 2. Dispatch, assembly and flags (prerequisite: group 1)

- [x] 2.1 Confirm that segment items are sent as `TREE_LABEL` items with the parent path as DeepL `context`, and that `flatPathContext` stays `FLAT_PATH`-only (design decision 4; "Segment units carry their parent path"). Verify: localhost WireMock body and grouping tests, and a preview test showing sibling grouping.
- [x] 2.2 Assemble `targetPath` in review, add it to the export and add `PATH_INCOMPLETE` (design decisions 5 and 7; "Assembled segment paths in export" and "Incomplete assembled paths"). Verify: unit and CLI tests for the assembled path, a missing ancestor, rows without a parent, other strategies (null), `SEGMENTS_MERGED` on labels, and a synthetic OOREP end-to-end run with `--flat-strategy segments` and mock.

- [x] 2.3 Add optional request pacing (design decision 8; "Optional request pacing"). Verify: settings parsing (range, default omitted from the fingerprint), a WireMock run test with an injected clock and sleeper showing spacing and exactly-once sends, a resume test, and a test that mock runs never wait.

## 3. Documentation and verification (prerequisite: groups 1–2)

- [x] 3.1 Document the strategy in `docs/translation-strategies.md` and `docs/translation-planning.md`, `targetPath` with `PATH_INCOMPLETE` in `docs/execution.md`, and `dispatch.minIntervalMillis` in `docs/translation-providers.md`. Verify: the documented commands run on the synthetic fixture.
- [x] 3.2 Run full verification. Verify: `./mvnw -B -ntp clean verify` passes locally on macOS, `openspec validate translate-flat-segments --strict` and `openspec validate --all --strict` pass, and `gitleaks git --redact .` and `git diff --check` are clean.

## Workflow follow-up

- Draft PR with `Refs #31`, then Codex review, then owner acceptance. After that, archive the change, sync the four specs and merge with owner approval.
- After merge, with owner authorization: a Sleep rerun with `--flat-strategy segments` (about 15k Free characters), compared with runs 1 and 2 on structure, headings, misreadings and a review sample.
  - Report `SEGMENTS_MERGED` separately for rows with a single-segment remainder and rows with a multi-segment remainder (404 rows in Sleep).
  - Decide on translation-only nodes from that rate.
