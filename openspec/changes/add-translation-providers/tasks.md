# Tasks

## 1. Provider domain

- [ ] 1.1 Add `domain.provider` value types: `RequestItem` (key, effective input ID, unit language pair, strategy, source, context, glossary terms, hints), `ProviderRequest` (request ID, provider, items in key order, key-to-effective-input mapping, the plan items each request item covers), `PreparedRequest` (body bytes, payload digest, text code points, body bytes count), `ProviderUsage` (billed characters, input, cached, output and reasoning tokens, each nullable for `UNKNOWN`; provider request and trace IDs; reported model; discrepancies), and `ProviderOutcome` (sealed `Translated` or `Failed` with `FailureKind` `NOT_SENT`, `REJECTED`, `RATE_LIMITED`, `QUOTA_EXHAUSTED`, `INVALID_OUTPUT` or `AMBIGUOUS`, a reason and an optional retry delay). Records holding text override `toString` to show sizes only. Verify with unit tests for the "Successful outcome is complete" and "Failure carries no partial results" invariants, and that `toString` never contains a source or translation.
- [ ] 1.2 Add the per-provider settings records (`MockSettings`, `DeepLSettings`, `OpenAiSettings`) with validation (limits within the provider caps of design D8, required `modelType`, OpenAI `model` and `maxOutputTokens`, base URL `https` or loopback `http` only) and `SettingsFingerprint` (`CanonicalEncoder` SHA-256 over provider, contract version, rule versions, prompt digest and request-affecting settings; no timeouts or credentials). Verify with unit tests for "Changed model changes the fingerprint", "Credential does not change the fingerprint", a pinned golden fingerprint per provider and every invalid setting.
- [ ] 1.3 Add `DispatchPermit`, `OptIn`, `BudgetReservation` and `GateRefusal` (all failing reasons in a fixed order). Verify with unit tests for equality and the refusal ordering.

## 2. Request building

- [ ] 2.1 Add `application.provider.RequestBuilder`. It reads a stored plan's `PROVIDER` items in plan order, keeps one request item per distinct effective input, groups by the provider's grouping key (DeepL: language pair, ancestor chain, glossary set; OpenAI and mock: language pair), splits by item count and serialized size, reports `OVERSIZED` items without truncation and assigns keys `k1…kN` per request. Verify with unit tests for "Shared effective input sent once", "Keys are request-local", "Siblings share one request", "Different contexts are split", "51 siblings" and "Oversized item reported, not truncated".
- [ ] 2.2 Add `PlanDispatchContext` loading for a stored plan: the snapshot's current rights, memory-only flag, per-item eligibility under the current right, current status and rights of each transmitted hint's supporting evidence, and the current approval of each transmitted glossary entry. Read it from the workspace through a read-only query port with a SQLite implementation. Verify with SQLite-backed tests for "Snapshot with unknown rights", "Evidence rejected after planning" and "Glossary entry retired after planning".
- [ ] 2.3 Verify that no request carries non-label data. A test builds every request of the synthetic plan fixture, whose rubrics have remedy links and grades, and asserts that no payload contains a remedy name, abbreviation, grade, native ID or row key ("Remedy data never transmitted").

## 3. Dispatch gate

- [ ] 3.1 Add `DispatchGate` with conditions 1–7 of design D9, the `ReservationLedger` and `CredentialSource` ports, and consumption only after every other condition passes. Verify with unit tests for each condition alone, "Several conditions fail", "Memory-only plan", "Opt-in for another provider", "Missing key" (no value echoed), "Reservation too small" (ledger unchanged) and "Two requests share a reservation".
- [ ] 3.2 Add the conservative cost computation from the plan's pinned profile: DeepL text code points × the `CHARACTER` price, and the OpenAI byte bound plus overhead × the input price plus `maxOutputTokens` × the output price, rounded up to scale 6 with checked arithmetic. Verify with unit tests for "OpenAI bound" (`0.007050` USD), "No price" (`COST_UNKNOWN`), currency mismatch and overflow rejection.
- [ ] 3.3 Add ArchUnit rules, each with a non-vacuity check: only `DispatchGate` creates a `DispatchPermit`; `java.net.http` only in `adapter.out.deepl` and `adapter.out.openai`; no network API in `adapter.out.mock`; `System.getenv` only in `adapter.out.environment` and the two network adapters. Verify with `ArchitectureTest` and `ArchitectureRulesNonVacuityTest`.

## 4. Mock adapter

- [ ] 4.1 Add `adapter.out.mock.MockProvider` (`mock-v1` output `MOCK[ru]: ` plus the reversed code points, computed usage, no permit needed) and test-only fault injection (drop, duplicate, reorder, empty, typed failure, delay). Verify with unit tests for "Repeated mock requests", "Injected cardinality fault" and each fault's outcome.

## 5. DeepL adapter

- [ ] 5.1 Add `adapter.out.deepl` translate `prepare` and `send` (`deepl-translate-v1`, `deepl-context-v1`) with positional mapping, cardinality and emptiness checks, the `detected_source_language` warning, `billed_characters` and `model_type_used` usage with the discrepancy record, the `HINTS_NOT_SUPPORTED` record, permit and digest verification, one HTTP request per send, and status, `Retry-After` and `X-Trace-ID` mapping. Verify with WireMock tests for "Request body" (byte-compared fixture), "Extra translation", "Empty translation rejected", "Billed characters reported", "Usage missing from a response", "Quota exhausted", `429` with `Retry-After` in seconds and as an HTTP date, `529`, `413`, `500`, "Permit for another payload" and "Item with hints".
- [ ] 5.2 Add DeepL glossary synchronization (`deepl-glossary-v1`): entry-set validation (`INVALID_TERM`, `DUPLICATE_SOURCE_TERM`), the language-pair feature check through `/v3/languages?resource=translate_text`, the content-addressed name, paged find, create with TSV, conflict refusal and the `456` mapping, all behind the gate's upload permit. Verify with WireMock tests for "Existing glossary reused", "Glossary creation needs a permit", "Conflicting source terms", an unsupported pair, a name conflict and `456`.

## 6. OpenAI adapter

- [ ] 6.1 Add the `oa-translate-v1` instructions resource (contract of `docs/translation-quality.md`, data-only framing) and `adapter.out.openai` `prepare` (`openai-responses-v1`: `store` `false`, no `tools`, `max_output_tokens`, the JSON user message, the strict key schema, optional settings only when configured, `X-Client-Request-Id`). Verify with WireMock body fixtures for "Request body", "Glossary and hints transmitted", "Schema lists exactly the keys" and "No configured model".
- [ ] 6.2 Add OpenAI `send` and response validation: `completed` status, `reasoning` items ignored, exactly one message, refusal, `incomplete`, strict duplicate-key parsing, exact key set and non-empty values; usage with cached and reasoning tokens, response `id`, `model` and `x-request-id`; the status and error-code mapping. Verify with WireMock tests for "Incomplete response", "Duplicate key in output", "Refusal", "Usage with reasoning tokens", "Spend limit reached", "Temporary rate limit", `insufficient_quota`, `401` and `500`.

## 7. HTTP behavior and safety

- [ ] 7.1 Add the shared HTTP classification of design D6 (`NOT_SENT` before connect, `AMBIGUOUS` after, 8 MiB response cap, `Retry-After` parsing) used by both network adapters. Verify with WireMock tests for "Connection refused", "Timeout after sending", a connection reset mid-response, `RESPONSE_TOO_LARGE`, and "Rate limit is returned, not retried" (exactly one request recorded).
- [ ] 7.2 Verify injection safety. For each provider, a test sends "Injection-like source text" and markup-like labels and asserts they appear verbatim as data values, with instructions, schema and every other field byte-identical to a baseline request. A stub reply that echoes instructions passes or fails only on structure.
- [ ] 7.3 Verify payload redaction. With debug logging captured, run the malformed, refused, `4xx` and `5xx` WireMock cases with sentinel source labels, keys and error bodies, and assert the log has the request ID, status and reason but no sentinel ("Malformed response at debug level", "Credentials from the environment only").

## 8. Settings, catalog and CLI

- [ ] 8.1 Add `adapter.out.filesystem.JsonProviderSettingsReader` (`repertory-provider-settings` v1, strict parsing, 1 MiB cap, credential-named fields rejected without echo) and `adapter.out.environment` credential lookup. Verify with unit tests for "Credential in a settings file", unknown fields, duplicates, a byte-order mark, wrong types and the size cap.
- [ ] 8.2 Add `ProviderCatalog`: per provider, the contract version, the verified date `2026-12-13`, rule versions and grouping and limit capabilities. Add `ProviderPreviewService` (read-only workspace, `RequestBuilder` and `prepare` without `send`, design D9 conditions 1–3 only, capability gaps, glossaries needed, per-request conservative cost when priced). Verify with service tests over the synthetic plan fixture imported with `external-processing=permitted` and with unknown rights.
- [ ] 8.3 Add the `provider` CLI group (`list`, `preview`) with text, `--json` and `--jsonl` output, `--show-payload`, exit codes 0, 2 and 3, and registration in the root help. Verify with `ProviderCliTest` for every new `cli-contract` scenario, a `--json --jsonl` conflict, `deepl` without `--settings`, and "Preview reads no credential" (sentinel environment variable never printed). Extend the `Offline startup` and network-isolation tests to `provider list` and `provider preview`.

## 9. Fixtures, examples and documentation

- [ ] 9.1 Add `examples/provider-settings.example.json` (placeholders, no keys, the example model name marked as a placeholder) and synthetic provider fixtures under `src/test/resources/providers/` (WireMock bodies citing the documentation they encode, a synthetic 4-label EN and DE smoke tree). Verify that `provider list --settings examples/provider-settings.example.json` exits 0, and that `gitleaks git --redact .` finds nothing.
- [ ] 9.2 Correct `examples/estimate-profile.example.json` so the translation role bills `["SOURCE"]` only, since DeepL does not bill `context` or glossary terms. Update the M3 tests and docs that assert figures derived from the example profile, and note the change in `docs/translation-planning.md`. Verify with the updated `PlanCliTest` and planning scenario tests.
- [ ] 9.3 Write `docs/translation-providers.md`:
  - the verified contracts with URLs and date
  - the settings file and fingerprint
  - gate conditions and refusal reasons
  - the outcome table and who retries what
  - capability gaps
  - the DeepL request count for the real plan
  - the conservative OpenAI bound assumption
  - the smoke-test procedure
  - DeepL glossary cleanup

  Update README (M4 status, `provider` commands), `docs/architecture.md` (packages, two-phase port, gate) and `docs/roadmap.md`. Verify by running every documented `provider` command against the packaged JAR; all exit as documented.

## 10. Evidence and verification

- [ ] 10.1 Add `ProviderLiveSmokeIT`. It is skipped unless `-Drepertory.provider.live=<deepl,openai>` and the matching key variable are set. It runs the synthetic tree through import with `external-processing=permitted`, plan, requests, a test opt-in, an in-memory ledger funded by `-Drepertory.provider.live.budget`, the real gate and the real adapters, and asserts the outcome type, cardinality or key set, usage fields and fingerprint. It prints counts, usage, model or model type and the verified date only. Verify that it is skipped by default (`./mvnw verify` reports it skipped). The owner runs it live and the results are recorded in the PR.
- [ ] 10.2 Record offline evidence: `provider preview` for `mock`, `deepl` and `openai` against the synthetic permitted plan (request counts, sizes, capability gaps, conservative costs). With the owner's opt-in, run `provider preview --provider deepl` against the real Synthesis plan workspace, which must report 0 requests and every item `EXTERNAL_PROCESSING_NOT_PERMITTED`. Print counts only and record them in the PR.
- [ ] 10.3 Run `openspec validate add-translation-providers --strict`, `./mvnw -B -ntp clean verify` and `gitleaks git --redact .`. Confirm with `git ls-files` that no real data, workspace, settings file with keys or live output is tracked. Record the commands and results.

## Workflow follow-up

- Keep the change active for independent review on a draft pull request that references #3. Request a Codex review.
- Archive with `openspec-archive-change` and sync the deltas only after review and owner approval. Then run `openspec validate --all --strict` and `./mvnw -B verify` again, and commit on the PR branch.
