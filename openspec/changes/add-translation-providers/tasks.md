# Tasks

## 1. Provider domain

- [x] 1.1 Add `domain.provider` value types:
  - `RequestItem`: key, effective input ID, unit language pair, strategy, source, context, glossary terms, hints, omitted hints, glossary entries not applied with cause
  - `ProviderRequest`: the `rq-id-v1` request ID, provider, items in key order, the key-to-effective-input mapping, and the plan items each request item covers
  - `PreparedRequest`: immutable body bytes, copied on construction and returned as copies; `pp-digest-v1` payload digest; operation; destination; text code points; body byte count
  - `ProviderUsage`: billed characters, input, cached, output and reasoning tokens, each nullable for `UNKNOWN`; provider request and trace IDs; reported model and service tier; discrepancies
  - `ProviderOutcome`: sealed `Translated` or `Failed`, with `FailureKind` (`NOT_SENT`, `REJECTED`, `RATE_LIMITED`, `QUOTA_EXHAUSTED`, `INVALID_OUTPUT` or `AMBIGUOUS`), a reason, an optional retry delay and `BillingCertainty` (`NOT_TRANSMITTED`, `USAGE_REPORTED` or `UNKNOWN`)

  Records holding text override `toString` to show sizes only. Verify with unit tests for:
  - "Successful outcome is complete" and "Failure carries no partial results"
  - "Caller mutates the body array"
  - "Same effective input, different providers"
  - billing certainty per failure kind
  - `toString` never containing a source or translation
- [x] 1.2 Add the per-provider settings records (`MockSettings`, `DeepLSettings`, `OpenAiSettings`, `DispatchSettings`) and `SettingsFingerprint`.
  - Validation per design D8: no `baseUrl`; the DeepL `plan` selects the official host; limits within the provider caps; required `modelType`, OpenAI `model` and `maxOutputTokens`; `serviceTier` only `default`; permit time-to-live 1–300 seconds; response cap at most 8 MiB.
  - `SettingsFingerprint`: `CanonicalEncoder` SHA-256 over provider, contract version, rule versions, prompt digest, resolved destination and every setting, including timeouts, deadline, response cap, candidate limit and permit time-to-live; no credentials.

  Verify with unit tests for:
  - "Changed model changes the fingerprint", "Changed timeout changes the fingerprint" and "Credential does not change the fingerprint"
  - a pinned golden fingerprint per provider
  - every invalid setting, including "Other service tier configured"
- [x] 1.3 Add `Operation`, `Destination`, `DispatchPermit`, `ConsumedPermit`, `Authorized`, `OptIn` (provider, plan ID and digest, operations), `BudgetReservation` (scope: plan ID and digest, provider, operation; currency; amount), `VerifiedGlossary` and `GateRefusal` (all failing reasons in a fixed order). Verify with unit tests for equality, binding fields and the refusal ordering.

## 2. Request building

- [x] 2.1 Add `application.provider.RequestBuilder`. It:
  - reads a stored plan's `PROVIDER` items in plan order
  - keeps one request item per distinct effective input
  - groups by the provider's grouping key (DeepL: language pair, ancestor chain and glossary set; OpenAI and mock: language pair)
  - splits by item count and serialized size, including the DeepL `glossary_id` allowance
  - reports `OVERSIZED` items without truncation
  - assigns keys `k1…kN` per request and deterministic `rq-id-v1` request IDs
  - records omitted hints and glossary entries not applied

  Verify with unit tests for "Shared effective input sent once", "Keys are request-local", "Rebuilt requests are identical", "Omitted inputs recorded", "Siblings share one request", "Different contexts are split", "51 siblings" and "Oversized item reported, not truncated".
- [x] 2.2 Add `PlanDispatchContext` loading for a stored plan:
  - the plan digest and snapshot ID
  - the snapshot's current rights and the memory-only flag
  - per-item eligibility under the current right
  - the current status and rights of each transmitted hint's supporting evidence
  - the current approval of each transmitted glossary entry

  Read it from the workspace through a read-only query port with a SQLite implementation. Verify with SQLite-backed tests for "Snapshot with unknown rights", "Evidence rejected after planning" and "Glossary entry retired after planning".
- [x] 2.3 Verify that no request carries non-label data. A test builds every request of the synthetic plan fixture, whose rubrics have remedy links and grades, and asserts that no payload contains a remedy name, abbreviation, grade, native ID or row key ("Remedy data never transmitted").

## 3. Dispatch gate and permits

- [x] 3.1 Add `DispatchGate.authorize` with conditions 1–8 of design D9:
  - provenance by rebuild and re-prepare
  - plan digest and request ID checks
  - rights, opt-in per operation and credential
  - price-role match
  - the reservation estimate
  - scoped atomic reservation consumption, last

  Add the `ReservationLedger`, `CredentialSource` and `Clock` ports, and an in-memory compare-and-set ledger for tests and the smoke IT. Verify with unit tests for:
  - each condition alone and "Several conditions fail"
  - "Arbitrary payload under a valid plan", "Request ID from another plan" and "Stale plan digest"
  - "Memory-only plan", "Opt-in for another provider", "Creation not opted in" and "Missing key" (no value echoed)
  - "Character price for OpenAI" and "Price for another model"
  - "Reservation too small" (ledger unchanged), "Two requests share a reservation", "Reservation for another provider", "Concurrent consumption" and "Lookup without reservation"
- [x] 3.2 Add the conservative reservation estimate from the plan's pinned price role, with its stated assumptions:
  - DeepL: text code points × the `CHARACTER` price
  - OpenAI: (body bytes + overhead) × the input price + `maxOutputTokens` × the output price
  - rounded up to scale 6 with checked arithmetic

  Verify with unit tests for "OpenAI estimate" (`0.007050` USD), "Assumptions stated", "No price" (`COST_UNKNOWN`), currency mismatch and "Overflowing estimate" (`COST_OVERFLOW`).
- [x] 3.3 Add `PermitRegistry` (atomic single use, in memory) and `DispatchService`. The service:
  1. consumes the permit, or returns `NO_PERMIT` or `PERMIT_ALREADY_USED`
  2. checks the expiry against the `Clock` (`PERMIT_EXPIRED`)
  3. revalidates conditions 2–5 (`AUTHORIZATION_STALE`)
  4. calls `send`

  Verify with unit tests for "No permit", "Sequential replay", "Concurrent replay" (16 threads, exactly one proceeds), "Expired permit" and "Rights withdrawn between authorization and send". The WireMock-backed replay tests are in 7.1.
- [x] 3.4 Add ArchUnit rules, each with a non-vacuity check:
  - only `DispatchGate` creates `DispatchPermit` and `Authorized`; only `PermitRegistry` creates `ConsumedPermit`; only `GlossaryResolver` creates `VerifiedGlossary`
  - `java.net.http` only in `adapter.out.http`, `adapter.out.deepl` and `adapter.out.openai`; no network API in `adapter.out.mock`
  - `System.getenv` only in `adapter.out.environment`
  - `OfficialDestinations` is the only production `DestinationPolicy`, and the environment reader the only production `CredentialSource`
  - no custom trust manager, hostname verifier or SSL context in production code

  Verify with `ArchitectureTest` and `ArchitectureRulesNonVacuityTest` ("Production code has no loopback policy").

## 4. Mock adapter

- [x] 4.1 Add `adapter.out.mock.MockProvider`: `mock-v1` output `MOCK[ru]: ` plus the reversed code points, computed usage, no permit needed and no cache. Add test-only fault injection (drop, duplicate, reorder, empty, typed failure, delay). Verify with unit tests for "Repeated mock requests", "No request cache", "Injected cardinality fault" and each fault's outcome.

## 5. DeepL adapter

- [x] 5.1 Add `adapter.out.deepl` translate `prepare` and `send` (`deepl-translate-v1`, `deepl-context-v1`):
  - the official host per plan and the final-size check after glossary resolution
  - positional mapping, cardinality and emptiness checks
  - the `detected_source_language` warning
  - `billed_characters` and `model_type_used` usage with the discrepancy record
  - the `HINTS_NOT_SUPPORTED` record
  - binding verification against the consumed permit
  - one HTTP request per send
  - status, `Retry-After`, `X-Trace-ID` and billing-certainty mapping

  Verify with WireMock tests for:
  - "Request body" (byte-compared fixture), "Extra translation" and "Empty translation rejected"
  - "Billed characters reported" and "Usage missing from a response"
  - "Quota exhausted", `429` with `Retry-After` in seconds and as an HTTP date, `529`, `413` and `500`
  - "Rejected request has unknown billing"
  - "Permit for another payload", "Permit for another destination" and "Permit under other settings"
  - "Final body over the limit after glossary resolution" and "Item with hints"
- [x] 5.2 Add `GlossaryResolver` and the DeepL glossary client (`deepl-glossary-v2`):
  - entry-set validation (`INVALID_TERM` covering empty, whitespace, control characters, line separators and over 1,024 bytes; `DUPLICATE_SOURCE_TERM`; `GLOSSARY_TOO_LARGE`; `LANGUAGE_PAIR_UNSUPPORTED` against the pinned pairs)
  - the content digest and derived name
  - lookup, entry retrieval and creation, each under its own single-use permit
  - exact TSV content comparison
  - `GLOSSARY_CONFLICT`
  - creation-response checks
  - `AMBIGUOUS` creation with no blind recreation
  - `456` mapped to `GLOSSARY_LIMIT`

  Verify with WireMock tests for:
  - "Equal entry sets", "Conflicting source terms", "Term with trailing whitespace" and "Unsupported pair"
  - "Existing glossary reused after content check", "Same name and count, different content" and "Several matching names"
  - "Glossary creation needs its own permit", "Glossary created under its permit" and "Lookup permit used for creation"
  - "Creation times out", "No blind recreation" and "Glossary limit on creation"

## 6. OpenAI adapter

- [x] 6.1 Add the `oa-translate-v1` instructions resource (contract of `docs/translation-quality.md`, data-only framing) and `adapter.out.openai` `prepare` (`openai-responses-v1`):
  - the official host
  - `store` `false`, `service_tier` `default`, no `tools`
  - `max_output_tokens`
  - the JSON user message and the strict key schema
  - optional settings only when configured
  - `X-Client-Request-Id`

  Verify with WireMock body fixtures for "Request body", "Glossary and hints transmitted", "Schema lists exactly the keys", "No configured model" and "Other service tier configured".
- [x] 6.2 Add OpenAI `send` and response validation:
  - `completed` status; `reasoning` items ignored; exactly one message
  - refusal, `incomplete`, strict duplicate-key parsing, exact key set and non-empty values
  - usage with cached and reasoning tokens, response `id`, `model`, `service_tier` and `x-request-id`
  - the tier discrepancy
  - status, error-code and billing-certainty mapping

  Verify with WireMock tests for:
  - "Incomplete response", "Reported usage on invalid output", "Duplicate key in output" and "Refusal"
  - "Usage with reasoning tokens" and "Response served at another tier"
  - "Spend limit reached", "Temporary rate limit", `insufficient_quota`, `401` and `500`

## 7. HTTP transport and safety

- [x] 7.1 Add `adapter.out.http.HttpTransport` and `OfficialDestinations` per design D6:
  - HTTP/1.1, redirect `NEVER`, `NO_PROXY`, no authenticator, default TLS
  - JVM property guards
  - binding, destination and transport checks before the credential read
  - the `BodySubscribers.limiting` response cap and the total deadline, enforced by a separate deadline wrapper that cancels the still-pending `sendAsync` future (not `orTimeout` on that future itself)
  - `NOT_SENT` and `AMBIGUOUS` classification with billing certainty, and `Retry-After` parsing

  Verify with WireMock tests for:
  - "Connection refused", "Timeout after sending" and "Slow body after headers" (including that the exchange is cancelled at the deadline, not only the returned outcome)
  - "Connection reset after the request arrived" and "Stale pooled connection"
  - "Oversized body stops early"
  - "Redirect not followed" (second stub records nothing) and "Untrusted destination reads no credential"
  - "Rate limit is returned, not retried" (exactly one request recorded)
  - "Replay after an ambiguous outcome" and "Concurrent replay" against a stub (exactly one request recorded)

  Run "Non-idempotent retry enabled in the JVM" and "Hostname verification disabled" in a forked surefire execution with those system properties.
- [x] 7.2 Verify injection safety. For each provider, a test sends "Injection-like source text" and markup-like labels and asserts they appear verbatim as data values, with instructions, schema and every other field byte-identical to a baseline request. A stub reply that echoes instructions passes or fails only on structure.
- [x] 7.3 Verify payload redaction. With debug logging captured, run the malformed, refused, redirect, `4xx` and `5xx` WireMock cases with sentinel source labels, keys, error bodies and `Location` values. Assert the log has the request ID, status and reason but no sentinel ("Malformed response at debug level", "Credentials from the environment only").

## 8. Settings, catalog and CLI

- [x] 8.1 Add `adapter.out.filesystem.JsonProviderSettingsReader` (`repertory-provider-settings` v1, strict parsing, 1 MiB cap, credential-named fields rejected without echo, `baseUrl` rejected as unknown) and `adapter.out.environment` credential lookup. Verify with unit tests for "Credential in a settings file", "Base URL in settings", unknown fields, duplicates, a byte-order mark, wrong types and the size cap.
- [x] 8.2 Add `ProviderCatalog` and `ProviderPreviewService`.
  - `ProviderCatalog` holds, per provider, the contract version, the verified date `2026-12-13`, rule versions, official destinations, the OpenAI retention statement, and grouping and limit capabilities.
  - `ProviderPreviewService` uses a read-only workspace and runs `RequestBuilder` and `prepare` without `send`. It applies D9 conditions 2–3 and the price-role check, and reports the recorded right and eligible request count, capability gaps, `UNRESOLVED` glossaries with no lookup, and per-request reservation estimates or `PRICE_PROFILE_MISMATCH`.

  Verify with service tests over the synthetic plan fixture imported with `external-processing=permitted` and with unknown rights, including "Preview of a request with glossary entries" and "Price role for another provider".
- [x] 8.3 Add the `provider` CLI group (`list`, `preview`) with text, `--json` and `--jsonl` output, `--show-payload`, exit codes 0, 2 and 3, and registration in the root help. Verify with `ProviderCliTest` for:
  - every new `cli-contract` scenario
  - "Provider list states retention"
  - a `--json --jsonl` conflict and `deepl` without `--settings`
  - "Preview reads no credential" (sentinel environment variable never printed)

  Extend the `Offline startup` and network-isolation tests to `provider list` and `provider preview`.

## 9. Fixtures, examples and documentation

- [x] 9.1 Add `examples/provider-settings.example.json` (placeholders, no keys, no `baseUrl`, the example model name marked as a placeholder) and synthetic provider fixtures under `src/test/resources/providers/`: WireMock bodies citing the documentation they encode, and a synthetic 4-label EN and DE smoke tree with its pinned SHA-256. Verify that `provider list --settings examples/provider-settings.example.json` exits 0, and that `gitleaks git --redact .` finds nothing.
- [x] 9.2 Correct `examples/estimate-profile.example.json` so the translation role bills `["SOURCE"]` only, since DeepL does not bill `context` or glossary terms. Update the M3 tests and docs that assert figures derived from the example profile, and note the change in `docs/translation-planning.md`. Verify with the updated `PlanCliTest` and planning scenario tests.
- [x] 9.3 Re-check, against the official documentation, the open contract points of design.md: the DeepL 50-text cap, DeepL `456` on glossary endpoints and OpenAI `X-Client-Request-Id`. Update the adapter, fixtures and design only if a point is contradicted, and record the URLs and date. Then write `docs/translation-providers.md`:
  - the verified contracts with source URLs and date
  - the settings file and fingerprint
  - trusted destinations and transport rules
  - gate conditions, permit binding, single use, freshness and refusal reasons
  - the outcome table with billing certainty and who retries what
  - capability gaps
  - the DeepL request count for the real plan, labeled as a hypothetical M3 estimate under permitted rights, next to its actual M4 eligible count of 0
  - the reservation-estimate assumptions, stating that it is not a billing bound
  - OpenAI retention (application state, abuse monitoring, Zero Data Retention)
  - the optional smoke-test procedure and its owner-authorization rule
  - DeepL glossary conflicts and cleanup

  Update README (M4 status, `provider` commands), `docs/architecture.md` (packages, two-phase port, gate, permit registry, transport) and `docs/roadmap.md`. Verify by running every documented `provider` command against the packaged JAR; all exit as documented.

## 10. Evidence and verification

- [x] 10.1 Add `ProviderLiveSmokeIT` per design D11.
  - It is skipped unless the provider property, the owner-set authorization property, the matching key variable and a budget are all present.
  - The budget is capped at the compiled maximum, with at most 2 requests per provider and no glossary creation.
  - The fixture is classpath-only and verified by SHA-256; no input path is accepted.
  - It prints counts, usage, model or model type and the verified date only.

  Verify offline for "Credentials alone do not go online", "Live test without authorization", "Budget above the cap" and "Fixture altered". `./mvnw verify` must report the test skipped even with key variables set. A live run is optional, not required for M4 completion, and happens only after the owner explicitly authorizes paid external requests for that run. If run, its results are recorded in the PR.
- [x] 10.2 Record offline evidence:
  - `provider preview` for `mock`, `deepl` and `openai` against the synthetic permitted plan: request counts, sizes, capability gaps, required glossaries and reservation estimates.
  - With the owner's opt-in, `provider preview --provider deepl` read-only against the real Synthesis plan workspace. It must report the recorded right `UNKNOWN`, 0 eligible requests and every item `EXTERNAL_PROCESSING_NOT_PERMITTED`. Record the hypothetical M3 workload (at least 22,205 DeepL requests) separately as an estimate.

  Print counts only and record them in the PR.

  Evidence (2026-12-14, owner opt-in for a local, read-only, counts-only preview; no `--show-payload`, no network request, rights unchanged): the real `synthesis.sqlite` imported with default rights into a temporary workspace outside the repository, a plan created with the example profile (no translation memory built, so 55,318 provider items), then `provider preview --provider deepl --json` with no key variables set. Result: recorded right `UNKNOWN`, plan problem `EXTERNAL_PROCESSING_NOT_PERMITTED`, 0 requests, 0 eligible requests, 55,318 items not sent, all `EXTERNAL_PROCESSING_NOT_PERMITTED`; stderr empty, exit 0. The workspace digest was unchanged by the preview, and the source file's size, modification time and SHA-256 were unchanged. The plan's hypothetical M3 estimate for this run (22,333 context groups, 22,469 requests) is an estimate only. The temporary workspace was deleted.
- [x] 10.3 Run `openspec validate add-translation-providers --strict`, `./mvnw -B -ntp clean verify` and `gitleaks git --redact .`. Confirm with `git ls-files` that no real data, workspace, settings file with keys or live output is tracked. Record the commands and results.

## 11. Implementation review follow-up (commit `9f46ea8`)

Prerequisite: the independent implementation review of PR #17 (CONDITIONAL GO) and the owner's decisions. Evidence: the targeted tests below fail on `9f46ea8` and pass after the fix; the change-wide checks of 11.6 pass.

- [x] 11.1 MAJOR-01: enforce single use of a `ConsumedPermit` at the final transmission boundary. `ConsumedPermit` carries a one-shot transmission claim that `HttpTransport` takes atomically after the binding check and before the destination, transport and credential checks (`PERMIT_ALREADY_USED`). Expiry, provenance and send-time revalidation stay in `DispatchService`. Verify with "Consumed permit replayed directly against the adapter" (after a success and after `AMBIGUOUS`), "Concurrent direct replay of a consumed permit" (`DeepLReplayTest`) and an OpenAI direct replay (`OpenAiProviderTest`), each asserting exactly one HTTP request.
- [x] 11.2 MAJOR-02: serialize `GlossaryResolver` per derived name from lookup through creation, replacing a lookup permit that expired while waiting. Keep the derived name claimed after any transmitted creation that was not definitively refused, including an invalid successful (`AMBIGUOUS` `GLOSSARY_CREATE_UNCERTAIN`) or mismatching response. Verify with "Concurrent resolutions", "Invalid successful creation response", "Mismatching created glossary not recreated" and "Creation refused by the provider may be attempted again" (`GlossaryResolverTest`).
- [x] 11.3 Codex P2: keep DeepL's reported `billed_characters` when a translation's text is invalid ("Usage kept when a translation field is invalid", `DeepLProviderTest`). Codex P2: report preview sizes with the reserved `glossary_id` allowance, without a fabricated ID in the payload ("Preview size includes the glossary allowance", `ProviderPreviewServiceTest`). The earlier Codex P2 on `orTimeout` cancellation was already addressed by task 7.1.
- [x] 11.4 Owner-accepted deviation from D2: requests are built from the plan's stored eligibility, and current authorization is evaluated per request. Synchronize design D2, the `translation-providers` requirement "Request identity independent of current authorization" and its scenario "Request IDs stable when rights are withdrawn" (`RequestBuilderTest`, `DispatchGateTest.snapshotWithUnknownRights`).
- [x] 11.5 Record the M5 technical backlog (design Risks, `docs/roadmap.md`): the per-request plan rebuild and hint re-evaluation may be quadratic at real scale; M5 uses an immutable execution context with targeted current-authorization checks. Update `docs/translation-providers.md` for 11.1–11.4.
- [x] 11.6 Run the targeted regression tests, `./mvnw -B -ntp clean verify`, `openspec validate --all --strict` and `gitleaks git --redact .`, and record the results in the PR.

## Workflow follow-up

- Keep the change active for independent review on a draft pull request that references #3. Request a Codex review.
- Archive with `openspec-archive-change` and sync the deltas only after review and owner approval. Then run `openspec validate --all --strict` and `./mvnw -B verify` again, and commit on the PR branch.
