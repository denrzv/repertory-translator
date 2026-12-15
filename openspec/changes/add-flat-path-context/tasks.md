# Tasks

## 1. Context and flags (prerequisite: none)

- [ ] 1.1 Add `deepl.flatPathContext` with backward-compatible canonical settings and fingerprint, chapter grouping in `RequestBuilder` and the `deepl-flat-context-v1` context in `DeepLProvider.body` (design decisions 1–3; "Shared ancestor context" and "Opt-in flat-path chapter context"). Verify: settings parsing tests; a golden test proving that fingerprints and payload digests of existing settings are unchanged; localhost WireMock request-body tests for both scenarios; and a `provider preview` grouping test.
- [ ] 1.2 Add the shared top-level segment helper, the `SEGMENTS_MERGED` and `INCONSISTENT_HEADING` flags and the run-level heading check (design decisions 2, 4 and 5; "Merged flat-path segments" and "Inconsistent flat-path headings"). Verify: unit tests cover every scenario, parentheses, ties and tree-label exemption. `run quality` and export tests show the codes with candidate quality unchanged.

## 2. Documentation and verification (prerequisite: group 1)

- [ ] 2.1 Document the setting and the context rule in `docs/translation-providers.md`, the new flags in `docs/execution.md`, and the flat-path context in `docs/translation-strategies.md`. Verify: the examples parse with the strict settings reader.
- [ ] 2.2 Run full verification. Verify: `./mvnw -B -ntp clean verify` passes, `openspec validate add-flat-path-context --strict` and `openspec validate --all --strict` pass, and `gitleaks git --redact .` and `git diff --check` are clean.

## Workflow follow-up

- Draft PR with `Refs #27`, then Codex review at the exact HEAD SHA, then owner acceptance. After that, archive the change, sync `deepl-provider` and `localization-quality`, and merge with owner approval.
- After merge, only with explicit owner authorization: a supervised rerun of Publicum Sleep with `flatPathContext: true` (about 52k Free characters). Compare `SEGMENTS_MERGED` (77 in run 1), `INCONSISTENT_HEADING` and lost chapter words against run 1, then decide on bulk use.
