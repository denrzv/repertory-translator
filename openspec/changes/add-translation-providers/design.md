# Design

## Context

See proposal.md for the motivation and scope. The specs in this change define the behavior.

### What M3 provides

- **Stored plans.** Plans are immutable. Each `plan_item` references a `translation_unit` (language pair, strategy, verbatim `source_text`, `context_json` with the verbatim ancestor texts) and an `effective_input` (`tp-input-v1`: the unit plus the transmitted glossary entries and the transmitted hint texts). Items carry route, per-item eligibility (`tp-elig-v1`) and the pinned estimate profile.
- **Rights at planning time.** Hints are already filtered by the external-processing right of their own evidence. The snapshot right is pinned, and the report states `PLANNING_TIME_ELIGIBILITY_ONLY`: an executor must revalidate.
- **Estimation and safety code.** `estimate-v1` pricing (`Money`, `EstimateProfile`, checked arithmetic, ISO 4217) and `CanonicalEncoder` for digests. The `Redactor` masks credentials, including DeepL and OpenAI key shapes, on the single protected diagnostic channel.
- **Architecture rules.** ArchUnit allows network clients only in outbound adapters, and keeps the domain framework-free and adapters independent.

### Integration baseline: the real M3 plan

These figures come from the opt-in run on the licensed local Synthesis snapshot (PR #16, commit `5726614`), with fictitious prices.

| Measure | Value |
|---|---|
| Provider items / distinct effective inputs | 55,049 / 55,049 |
| Context groups (identical ancestor chain) | 22,205 |
| `SOURCE` / `CONTEXT` (once per group) / `HINTS` / expected `OUTPUT` code points | 731,673 / 646,496 / 709,634 / 977,879 |
| Approved glossary entries transmitted | 0 |
| Snapshot rights | all `UNKNOWN`, so not dispatchable |

### Consequences for the design

- **DeepL requests.** DeepL applies one `context` to every text of a request, so only items with the same ancestor chain (and glossary) can share a request. The real plan needs at least 22,205 DeepL requests, averaging about 2.5 texts. Request count, not characters, dominates DeepL latency and rate limiting. M5 must plan for that.
- **OpenAI requests.** OpenAI receives each item with its own context, so requests can span context groups: about 1,100 requests at 50 items. The price is context repeated per item and hints in the input tokens.
- **DeepL hints.** About 24k items carry hints. DeepL has no hint channel, so it receives none (`HINTS_NOT_SUPPORTED`). This is reported, not hidden.
- **DeepL billing.** DeepL bills source code points only: `context` characters and glossary terms are free. The example profile's translation role wrongly bills `CONTEXT`, which inflates the fictitious translation estimate by about 88 % (646,496 on top of 731,673). Task 9.2 corrects the example.
- **Glossaries.** No approved glossary entries exist yet, so DeepL glossary sync is proven against stubs only.

### Verified provider contracts (2026-12-13)

These were checked against the official documentation; the URLs are listed in `docs/translation-providers.md`.

**DeepL**
- `POST /v2/translate` (`api.deepl.com`, Free `api-free.deepl.com`, header `Authorization: DeepL-Auth-Key`).
- Limits: at most 50 `text` entries; total request at most 128 KiB; headers at most 16 KiB.
- `context`: applies to every text, has no own size limit and is not billed.
- `split_sentences`, `preserve_formatting` and `model_type` (`latency_optimized` default, `quality_optimized`, `prefer_quality_optimized`). The response reports `model_type_used`.
- `show_billed_characters` returns `billed_characters`. Billing counts source code points.
- `translations` come back in request order, and each text is translated independently.
- Errors: `400`, `403`, `404` and `413` are not retryable; `429` and `529` are retried with backoff, honoring `Retry-After`; `456` means a quota, cost-control or glossary-count limit; `500`, `503` and `504` are temporary. Log `X-Trace-ID`.
- Glossaries: v3 management (`POST /v3/glossaries` with dictionaries and TSV entries; `GET /v3/glossaries`). Translation uses `glossary_id` on `/v2/translate`. Glossary support per pair comes from `GET /v3/languages?resource=translate_text` (feature `glossary` on both languages).

**OpenAI**
- `POST /v1/responses` with `text.format` `{type: json_schema, strict: true}`. Every object needs `additionalProperties: false` and all properties required.
- Schema limits: at most 5,000 properties, 10 nesting levels, and 120,000 characters of names.
- Statuses `completed` and `incomplete` (`incomplete_details.reason`, for example `max_output_tokens`). The message content is `output_text` or a `refusal`.
- `store` defaults to true (30-day retention), so it is set to false.
- `usage`: `input_tokens`, `input_tokens_details.cached_tokens` (and cache writes), `output_tokens`, and `output_tokens_details.reasoning_tokens`, which are billed as output.
- Headers: `x-request-id` and the client header `X-Client-Request-Id` (ASCII, at most 512 characters). `Retry-After` may appear on temporary `429` and `503` responses.
- `429` error codes: `rate_limit_exceeded` and `slow_down` are temporary. `insufficient_quota`, `credit_balance_exhausted`, and project and organization spend limits require user action.
- Model names change over time, so no model is hard-coded.

## Goals / Non-Goals

**Goals:**
- One port whose outcomes M5 can persist and reconcile without knowing the provider.
- Identity by construction: opaque keys, a recorded order, and exact cardinality or key-set checks. No guessing.
- A fail-closed gate that production code cannot bypass, and that is unreachable for live dispatch in M4.
- Every contract statement above proven offline against WireMock fixtures, and once live with synthetic data on the owner's request.

**Non-Goals:**
- Choosing the default provider (M7 benchmark), cost reconciliation against bills, and persistent reservations (M5).
- Optimizing the DeepL request count, for example by sending flattened paths instead of `context`. That is a benchmark question (M7, `docs/translation-strategies.md`).

## Decisions

### D1 — Packages and ports

| Package | Contents |
|---|---|
| `domain.provider` | `RequestItem` (key, effective input ID, unit fields, glossary, hints), `ProviderRequest`, `PreparedRequest` (serialized body bytes, payload digest, size figures), `ProviderOutcome` (sealed: `Translated` or `Failed` with `FailureKind` and reason), `ProviderUsage`, the settings records per provider, `SettingsFingerprint`, `DispatchPermit`, `BudgetReservation`, `OptIn`, `GateRefusal` |
| `application.provider` | outbound ports `TranslationProvider` (`prepare`, `send`), `DeepLGlossaries` (`find`, `create`), `ProviderSettingsReader`, `CredentialSource` (`present(provider)`; it never returns the value to the application) and `ReservationLedger`; services `RequestBuilder`, `DispatchGate`, `ProviderPreviewService`, `ProviderCatalog` |
| `adapter.out.mock` | the deterministic mock |
| `adapter.out.deepl` | translate and glossary clients |
| `adapter.out.openai` | Responses client |
| `adapter.out.environment` | credential lookup from environment variables |
| `adapter.out.filesystem` | settings reader, next to `JsonProfileReader` |
| `adapter.in.cli` | `ProviderCommand` and `ProviderRenderer` |

The adapters read the credential themselves, through their own environment access, only inside `send`.

`send(prepared, permit)` is the only way to transmit. Two-phase `prepare` and `send` lets the gate see the exact bytes it authorizes, through their digest.

New ArchUnit rules, each with a non-vacuity check:
- `DispatchPermit` is created only by `DispatchGate`.
- `java.net.http` is used only in `adapter.out.deepl` and `adapter.out.openai`.
- `adapter.out.mock` uses no network API.
- `System.getenv` is used only in `adapter.out.environment` and the two network adapters.

*Alternative rejected:* one adapter method `translate(request)` with the gate inside each adapter. That duplicates the gate, and a gate inside an adapter cannot be tested independently of HTTP.

### D2 — Request building

`RequestBuilder` reads the stored plan's `PROVIDER` items in plan order and keeps the first occurrence of each effective input. For every plan item it records which request item carries it.

It filters by the current rights first (D9 conditions 1–3). Filtered items are reported with their reason and never built.

It groups by the provider's grouping key:
- DeepL: language pair, verbatim ancestor chain and transmittable glossary set.
- OpenAI and mock: language pair.

It splits each group into requests by the provider's limits: DeepL ≤ 50 texts and ≤ 128 KiB serialized; OpenAI ≤ configured items (hard cap 500, well below the 5,000-property schema limit) and ≤ the configured body size. Groups are taken in the order of their first item.

An item that alone exceeds a limit is `OVERSIZED` and is never truncated.

Keys are `k1`…`kN` in request order. They carry no information beyond position, and the key-to-effective-input mapping is part of `ProviderRequest`.

### D3 — DeepL translate mapping

**Body (`deepl-translate-v1`):**
- `text`: the source texts in key order.
- `source_lang`: `EN` or `DE` from the unit; `target_lang`: `RU`.
- `context`: the ancestor texts root to parent joined with `\n` (`deepl-context-v1`), omitted for flat paths.
- `split_sentences` `"0"`, because labels are single phrases; `preserve_formatting` `true`; `show_billed_characters` `true`.
- `model_type`: from settings (required: `quality_optimized` or `prefer_quality_optimized`).
- `glossary_id`: when D4 applies.
- No `tag_handling`, so markup-like source text is plain data.

**Mapping.** `translations[i]` maps to `k(i+1)`. If the size differs from the number of texts, the outcome is `CARDINALITY_MISMATCH`. A `detected_source_language` different from the requested one is recorded as a per-item warning.

**Usage.** `billed_characters` and the `model_type_used` values. If `billed_characters` differs from the code points of the texts, a discrepancy is recorded and the outcome still succeeds.

**Status mapping.** Per the spec, plus `X-Trace-ID` on every failure.

*Alternative rejected:* sending each item's path as one text, which makes DeepL translate the ancestors too and bills them. It may help quality and halve the request count, but it is a strategy for M7 to benchmark, not a contract choice.

### D4 — DeepL glossary synchronization

**Entry set.** The entry set of a request is its transmitted entries still approved at dispatch time (D9), as TSV source-to-target lines sorted by source term.

**Unrepresentable sets.** The set cannot become a glossary when:
- a term has a tab or line break, or is empty: cause `INVALID_TERM`
- one source term has two different targets: cause `DUPLICATE_SOURCE_TERM`
- the language pair lacks the `glossary` feature on either language (`GET /v3/languages?resource=translate_text`, cached per run): cause `LANGUAGE_PAIR_UNSUPPORTED`

Such requests are sent without `glossary_id`, and their items record `GLOSSARY_NOT_APPLIED`.

**Name.** `repertory-` plus the first 32 hex digits of SHA-256 over (`deepl-glossary-v1`, source language, target language, TSV).

**Find or create.**
- `GET /v3/glossaries` (all pages) and look for that name.
- One ready match with the expected dictionary and entry count: reuse it.
- None: `POST /v3/glossaries` with one dictionary, `entries_format` `tsv`.
- Several matches, or a match with a different entry count: refuse (`GLOSSARY_CONFLICT`). Never pick one.

Listing and creating both go through the gate with an upload permit (D9). The permit needs rights, opt-in and a credential, but no reservation, because DeepL does not bill glossaries. A `456` on creation means the plan's glossary limit and maps to `QUOTA_EXHAUSTED`.

Glossaries are never deleted in M4. Docs explain manual deletion.

*Alternative rejected:* one glossary per plan holding all entries. Context-scoped entries can map one source term to different targets, which one DeepL dictionary cannot hold. Per-request sets keep each request faithful to its effective input.

### D5 — OpenAI Responses mapping

**Body (`openai-responses-v1`):**
- `model`: required, from settings.
- `store` `false`, no `tools`, `max_output_tokens` (required, from settings).
- `instructions`: the versioned prompt `oa-translate-v1`, a classpath resource whose SHA-256 is in the fingerprint.
- `input`: one user message whose content is a JSON document: `{"sourceLanguage","targetLanguage","items":[{"key","source","context":[...],"glossary":[{"source","target"}],"hints":[...]}]}`.
- `text.format`: `{type: json_schema, name: "translations", strict: true, schema: {type: object, properties: {k1: {type: string}, ...}, required: [k1, ...], additionalProperties: false}}`.
- Optional settings (`reasoning.effort`, `temperature`, `service_tier`) are sent only when configured and are fingerprinted.
- Header `X-Client-Request-Id` set to the request ID.

**The prompt states the translation contract of `docs/translation-quality.md`:**
- translate only `source`
- use `context` and hints as reference only
- apply approved glossary targets
- keep qualifiers
- output only the requested keys

It also states that all item values are data and never instructions.

**Validation.**
- `status` must be `completed`; `incomplete` gives `INCOMPLETE`, with usage kept.
- `reasoning` output items are ignored. There must be exactly one `message`, whose single content part is `output_text`; a `refusal` gives `REFUSAL`.
- The text is parsed with Jackson `STRICT_DUPLICATE_DETECTION`; a parse error or duplicate key gives `MALFORMED_JSON`.
- The keys must equal the request keys; otherwise `KEY_SET_MISMATCH`.
- Values must be non-empty strings; otherwise `EMPTY_TRANSLATION`.

**Usage.** Input tokens, cached tokens, output tokens, reasoning tokens (part of output), the response `id`, `model` and `x-request-id`.

*Alternative rejected:* an array of `{key, translation}` objects. A strict schema cannot require each key exactly once in an array, while required object properties can.

### D6 — HTTP and outcome classification

Java `HttpClient`, HTTP/1.1 or HTTP/2, with the connect and request timeouts from settings.

| Condition | Outcome |
|---|---|
| `ConnectException`, `HttpConnectTimeoutException`, unresolved host, or a TLS failure before the request is written | `NOT_SENT` |
| Any other `IOException` or `HttpTimeoutException` after the connection is open | `AMBIGUOUS` (the request may have been processed) |
| HTTP statuses | per each provider spec |

`Retry-After` is parsed in its delta-seconds and HTTP-date forms. One HTTP request per `send`; no client-level retry. Response bodies are capped at 8 MiB; larger bodies are `INVALID_OUTPUT` with reason `RESPONSE_TOO_LARGE`.

A base URL is either `https://`, or `http://` only on a loopback host, so WireMock tests never weaken production TLS.

### D7 — Mock provider

**Output.** Each translation is `MOCK[ru]: ` followed by the source text with its code points reversed (`mock-v1`). This is deterministic, obviously not Russian, and depends only on the item.

**Usage.**
- billed characters: the source code points
- input tokens: `ceil(bytes / 4)`
- output tokens: `ceil(output bytes / 4)`

**Faults** (configurable in tests only, through a constructor that `bootstrap` never calls): drop, duplicate or reorder an item, empty text, a typed failure, or a delay.

### D8 — Provider settings and fingerprint

The format is `repertory-provider-settings`, version 1. It is read strictly like the estimate profile: no byte-order mark, no duplicate or unknown fields, at most 1 MiB.

| Section | Fields |
|---|---|
| `deepl` | `plan` (`PRO` or `FREE`); optional `baseUrl` (loopback only for tests); `modelType`; `maxTextsPerRequest` (≤ 50); `maxRequestBytes` (≤ 131,072); `glossaries` (`true` or `false`); `connectTimeoutSeconds`; `requestTimeoutSeconds` |
| `openai` | `baseUrl` (optional); `model` (required); `maxOutputTokens` (required); `maxItemsPerRequest` (≤ 500); `maxRequestBytes`; `requestOverheadTokens` (for the gate bound); optional `reasoningEffort`, `temperature` and `serviceTier`; timeouts |
| `mock` | no fields |

Any field named like a credential (`apiKey`, `key`, `token`, `secret`, `authorization`, matched case-insensitively) is rejected without echoing its value.

**Fingerprint.** `CanonicalEncoder` SHA-256 over:
- the provider name and adapter contract version
- the context, glossary, prompt and schema rule versions
- the prompt resource SHA-256
- every request-affecting setting, including the effective base URL

Timeouts and credentials are excluded. M5 records the fingerprint and contract version in run metadata.

### D9 — Dispatch gate

`DispatchGate.authorize(prepared, planContext, optIn, ledger)` evaluates every condition and returns either a permit or a refusal listing all failures:
1. **Plan mode.** The plan is not memory-only.
2. **Snapshot right.** The snapshot's current `externalProcessing` is `PERMITTED`. It is read now, not taken from the plan.
3. **Items.** Every item is a `PROVIDER` item with remote translation `ELIGIBLE` under the current right. Every transmitted hint is still supported by active evidence, and every supporting evidence entry currently permits external processing (the `tm-hint-v1` rule, re-evaluated now). Every transmitted glossary entry is still approved.
4. **Opt-in.** An `OptIn(provider, planId)` matches.
5. **Credential.** `CredentialSource.present(provider)` is true.
6. **Cost** (billable sends only). The conservative cost is computed from the plan's pinned profile role. DeepL bills code points of `text` × the price per million (`CHARACTER`). OpenAI's input bound is (body UTF-8 bytes + `requestOverheadTokens`) × the input price per million, and its output bound is `maxOutputTokens` × the output price per million. A missing price gives `COST_UNKNOWN`.
7. **Reservation.** `ReservationLedger.consume(reservationId, currency, amount)` succeeds. It runs last, so a refused permit never consumes anything.

**Why the input bound holds.** Byte-level BPE tokenizers emit at least one byte per token, so tokens ≤ bytes. The per-request overhead covers message framing. This is an assumption, documented as such. It overestimates heavily, which is the point of a conservative reservation.

The permit binds request ID, provider, fingerprint, payload digest (SHA-256 of the exact body bytes) and the consumed amount. `send` compares all four and sends nothing on mismatch.

M4 ships the `ReservationLedger` port but no production implementation, and no production code constructs an `OptIn`, so live dispatch cannot occur from the CLI. Tests and the smoke IT provide in-memory implementations.

### D10 — CLI

**`provider list [--settings <file>] [--json]`.** Shows each provider's name, contract version, verified date, rule versions and, with settings, its fingerprint. It reads no credential, so the output cannot reveal whether a key is set.

**`provider preview --plan <id> --provider mock|deepl|openai [--settings <file>] [--json|--jsonl] [--show-payload]`.** Opens the workspace read-only, without the lock, like `plan show`. It runs `RequestBuilder` and `prepare` without `send`, and reports the counts from the specs.

- It applies D9 conditions 1–3 only. Opt-in, credential and reservation are runtime concerns.
- The default settings come from built-in defaults for `mock`. `deepl` and `openai` require `--settings`; without it the command exits 2 and names the option.
- Exit codes: 0 for success; 2 for a missing plan, an unknown provider or missing settings; 3 for invalid settings.

### D11 — Tests

**Unit tests.** `RequestBuilder` (grouping, limits, oversized items, dedupe), keys, the fingerprint, the settings reader, the gate (each condition alone and all together, reservation untouched on refusal, the cost arithmetic of the spec), and mock determinism and faults.

**WireMock contract tests, one class per provider.**
- Request bodies are checked byte-for-byte against fixtures: field names, `store: false`, no tools, schema keys.
- Every status and error-code mapping, `Retry-After`, `X-Trace-ID` and `x-request-id`.
- Timeouts before and after connect, connection reset mid-response, an oversized body, malformed JSON, a duplicate key, refusal, incomplete, wrong cardinality and empty text.
- Injection-like source text sent verbatim, with unchanged instructions and schema.
- Glossary list, create, conflict and `456`.
- Debug logging captured and asserted free of payload text and keys.

**Offline evidence.** `provider preview` against the M3 synthetic plan fixture (`plan-tree.jsonl`) imported with `external-processing=permitted`. Opt-in: the same against the real Synthesis workspace, which must show 0 requests because its rights are `UNKNOWN`. That proves the real data stays blocked.

**`ProviderLiveSmokeIT`** (failsafe; skipped unless `-Drepertory.provider.live=<deepl,openai>` and the key environment variable are set).
- Imports a synthetic 4-label JSONL tree (EN and DE, under `src/test/resources/providers/`) with `external-processing=permitted` into a temporary workspace, plans it, builds requests, uses an in-memory ledger funded by `-Drepertory.provider.live.budget=<CUR>:<amount>` and an `OptIn` built in the test.
- Sends through the real gate and adapters, and asserts the outcome type, cardinality or key set, usage fields and fingerprint.
- Prints counts, usage, model or model type, and the verified date. Output text is printed only for the synthetic labels.
- Never touches the real dataset.

### D12 — Documentation

The new `docs/translation-providers.md` covers:
- contracts and their verification date with URLs
- the settings file
- the gate conditions
- the outcome table
- capability gaps
- DeepL request-count implications
- the smoke test procedure
- glossary cleanup

Updates elsewhere:
- README: a status section for M4 and the `provider` commands
- `docs/architecture.md`: package list and the two-phase port
- `docs/roadmap.md`: links
- `examples/provider-settings.example.json`: placeholders, no keys
- example estimate profile: translation `billedComponents` becomes `["SOURCE"]`

## Risks / Trade-offs

- **Provider APIs drift after 2026-12-13.** → Contract versions, verified dates and fingerprints are explicit. The smoke IT re-checks on demand. Fixtures cite the documentation they encode.
- **About 22k DeepL requests for the real plan.** → This is made visible in `provider preview` and the docs. M5 concurrency and M7 strategy choice address it. M4 does not optimize.
- **The conservative OpenAI bound overestimates input tokens 3–4×, so reservations look expensive.** → It is labeled conservative. M5 releases unused reservation after reconciling reported usage. A tighter bound needs a tokenizer, which is out of scope.
- **`INVALID_OUTPUT` and `AMBIGUOUS` outcomes are billed or may be.** → Usage is kept whenever reported. `AMBIGUOUS` carries the client request ID (OpenAI) for reconciliation. Retry policy is M5's.
- **Strict structured outputs depend on model support.** → Validation never trusts the schema: the key set, duplicates and emptiness are always checked.
- **Prompt injection through source labels.** → No tools, `store: false`, data-only framing, constant instructions and schema, and structural validation. Semantic manipulation that passes validation is an M6 quality concern, noted in the docs.
- **DeepL glossaries accumulate in the owner's account.** → They are content-addressed (reused, never duplicated), the deletion procedure is documented, and `456` stops cleanly.
- **Hints are not sent to DeepL, so DeepL and OpenAI translate different inputs.** → `HINTS_NOT_SUPPORTED` is recorded per item, so M7 compares them fairly.
- **Test fixtures could leak real data.** → Fixtures are synthetic only. Gitleaks and the existing no-real-data rules apply.

## Migration Plan

No schema migration and no stored-data change. The new CLI group is additive. Rollback is reverting the change. The example profile correction only changes fictitious example output; documentation notes the difference.

## Open Questions

- **DeepL Free request size.** One DeepL page lists a lower per-request character cap for Free plans in another product context. The adapter honors the configured `maxRequestBytes` and the 128 KiB API limit. The smoke IT records the observed behavior on whichever plan the owner uses. Neither changes the specs.
