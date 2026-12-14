# Design

## Context

See proposal.md for the motivation and scope. The specs in this change define the behavior.

This revision answers the independent specification review of commit `209b7f3`. The changes are single-use permits, payload provenance and binding, trusted endpoints, content-verified DeepL glossaries, provider-matched pricing with scoped reservations, a transport that cannot replay requests, and corrected retention, payload-identity, preview and fingerprint semantics. The accepted architecture, stack and scope are unchanged.

### What M3 provides

- **Stored plans.** Plans are immutable and have a digest (`tp-id-v1`) over their definition (snapshot, pinned rights, language pair, mode, memory-only flag, filters, profile digest and rule versions) and ordered items. Each `plan_item` references a `translation_unit` (language pair, strategy, verbatim `source_text`, `context_json` with the verbatim ancestor texts) and an `effective_input` (`tp-input-v1`: the unit plus the transmitted glossary entries and the transmitted hint texts). Items carry route, per-item eligibility (`tp-elig-v1`) and the pinned estimate profile.
- **Rights at planning time.** Hints are already filtered by the external-processing right of their own evidence. The snapshot right is pinned, and the report states `PLANNING_TIME_ELIGIBILITY_ONLY`: an executor must revalidate.
- **Estimation and safety code.** `estimate-v1` pricing (`Money`, `EstimateProfile`, checked arithmetic, ISO 4217) and `CanonicalEncoder` for digests. The `Redactor` masks credentials, including DeepL and OpenAI key shapes, on the single protected diagnostic channel.
- **Architecture rules.** ArchUnit allows network clients only in outbound adapters, and keeps the domain framework-free and adapters independent.

### Integration baseline: the real M3 plan

These figures come from the opt-in run on the licensed local Synthesis snapshot (PR #16, commit `5726614`), with fictitious prices. They are an M3 workload estimate under the hypothesis that rights were permitted. They are not an M4 dispatch result.

| Measure | Value |
|---|---|
| Provider items / distinct effective inputs | 55,049 / 55,049 |
| Context groups (identical ancestor chain) | 22,205 |
| `SOURCE` / `CONTEXT` (once per group) / `HINTS` / expected `OUTPUT` code points | 731,673 / 646,496 / 709,634 / 977,879 |
| Approved glossary entries transmitted | 0 |
| Snapshot rights | all `UNKNOWN`, so not dispatchable |

The actual M4 result for this snapshot is fixed by its recorded rights. The right stays `UNKNOWN`, so `provider preview` reports 0 eligible requests and every item `EXTERNAL_PROCESSING_NOT_PERMITTED`. M4 does not change that right.

### Consequences for the design

- **DeepL requests (hypothetical).** DeepL applies one `context` to every text of a request, so only items with the same ancestor chain (and glossary) can share a request. If the rights were ever permitted, the plan would need at least 22,205 DeepL requests, averaging about 2.5 texts. Request count, not characters, would dominate DeepL latency and rate limiting. M5 must plan for that.
- **OpenAI requests (hypothetical).** OpenAI receives each item with its own context, so requests can span context groups: about 1,100 requests at 50 items. The price is context repeated per item and hints in the input tokens.
- **DeepL hints.** About 24k items carry hints. DeepL has no hint channel, so it receives none (`HINTS_NOT_SUPPORTED`). This is reported per item, not hidden.
- **DeepL billing.** DeepL bills source code points only: `context` characters and glossary terms are free. The example profile's translation role wrongly bills `CONTEXT`, which inflates the fictitious translation estimate by about 88 % (646,496 on top of 731,673). Task 9.2 corrects the example.
- **Glossaries.** No approved glossary entries exist yet, so DeepL glossary resolution is proven against stubs only.

### Verified provider contracts (2026-12-13)

Checked against the official documentation on 2026-12-13. `docs/translation-providers.md` repeats these URLs and the verification date.

**DeepL**
- Sources:
  - https://developers.deepl.com/api-reference/translate
  - https://developers.deepl.com/api-reference/multilingual-glossaries
  - https://developers.deepl.com/api-reference/openapi.yaml
  - https://developers.deepl.com/docs/customize/managing-glossaries
  - https://developers.deepl.com/docs/getting-started/your-first-api-request
- Hosts: `https://api.deepl.com` (Pro) and `https://api-free.deepl.com` (Free). Header `Authorization: DeepL-Auth-Key <key>`.
- `POST /v2/translate`: the request is at most 128 KiB, and `413` means it is too large. The 50-text cap comes from the original verification. The translate reference fetched in this revision does not restate it, so 50 stays a conservative configured cap, and the cap is recorded under Open Questions for re-checking.
- `context`: applies to every text and is not billed. `split_sentences`, `preserve_formatting`, `model_type` and `model_type_used`, `show_billed_characters` and `billed_characters`. Translations come back in request order.
- `glossary_id` does not require `source_lang`. The adapter always sends `source_lang`, so no language detection is involved.
- Errors: retry `429` and `5xx` with backoff, do not retry `456` or `400`, and log `X-Trace-ID`. Redirects and idempotency keys are not documented.
- v3 glossaries:
  - `POST /v3/glossaries` takes `name` and `dictionaries` (`source_lang`, `target_lang`, `entries`, `entries_format` `tsv` or `csv`) and returns `201` with `glossary_id`, `name`, `dictionaries` (with `entry_count`) and `creation_time`.
  - `GET /v3/glossaries` lists metadata only. The specification defines no pagination.
  - `GET /v3/glossaries/{id}/entries?source_lang=&target_lang=` returns the entries, currently as TSV only.
  - `PATCH /v3/glossaries/{id}` merges entries, and `PUT /v3/glossaries/{id}/dictionaries` replaces a dictionary. Glossaries are therefore **mutable**.
  - The documentation does not say that names are unique.
  - `456` on the glossary endpoints is described as too many recent glossary requests, while the general guidance describes `456` as exhausted quota.
- Glossary limits:
  - Each source term, target term and glossary name is at most 1,024 UTF-8 bytes.
  - Entries must not be empty or contain control characters, Unicode newlines or leading or trailing whitespace, and source terms must not repeat.
  - A glossary holds at most 10 MiB (the API reference) or 10 MB per dictionary (the guide). The lower 10 MiB is used.
  - An account holds at most 1,000 glossaries (the API reference). The guide says the limit depends on the plan.
  - Thai is unsupported. EN→RU and DE→RU are supported pairs, pinned in the adapter.
- Billing: no page states a charge for glossary operations. They are treated as unpriced and counted, not reserved.

**OpenAI**
- Sources (the platform.openai.com URLs redirect to developers.openai.com):
  - https://developers.openai.com/api/reference/resources/responses/methods/create
  - https://developers.openai.com/api/docs/guides/your-data
  - https://developers.openai.com/api/docs/guides/reasoning
  - https://developers.openai.com/api/docs/pricing
  - https://developers.openai.com/api/docs/guides/flex-processing
  - https://developers.openai.com/api/docs/guides/priority-processing
  - https://developers.openai.com/api/docs/guides/error-codes
  - https://developers.openai.com/api/docs/guides/background
- Host and path: `https://api.openai.com/v1/responses`.
- Structured output: `text.format` `{type: json_schema, strict: true}`. Every object needs `additionalProperties: false` and all properties required. Schemas allow at most 5,000 properties, 10 nesting levels and 120,000 characters of names.
- Statuses are `completed` and `incomplete` (`incomplete_details.reason`, for example `max_output_tokens`). Message content is `output_text` or a `refusal`.
- **Retention.** `store` defaults to `true`, which gives 30-day application-state retention, so the adapter sends `false`.
  - `store: false` does **not** guarantee that no provider-side copy exists. Abuse-monitoring logs are kept for up to 30 days by default regardless of `store`.
  - Zero Data Retention needs OpenAI's prior approval.
  - Background mode stores data even with `store: false`, and is not used. Prompt caching may keep encrypted state for a limited time.
- `max_output_tokens` bounds visible output and reasoning tokens together, and reasoning tokens are billed as output. Cached input has its own lower price.
- `service_tier`: `auto`, `default`, `flex`, `scale`, `priority`, `fast` and `ultrafast`, with different prices. `auto` resolves to the project setting. The response reports the tier actually used. M4 always sends `default`.
- `429` error codes: `rate_limit_exceeded` and `slow_down` are temporary. `insufficient_quota`, `credit_balance_exhausted`, and project and organization spend limits need user action. `Retry-After` may appear.
- Not found in the pages read: an idempotency key for `POST /v1/responses`, and whether a request is billed when the client times out. `X-Client-Request-Id` was in the original verification but was not found again in this revision's partial read of the reference, so task 9.3 re-checks it. An unconfirmed header is never needed for correctness: it is only a reconciliation aid.
- Model names change over time, so no model is hard-coded.

**JDK 25 `java.net.http`**
- Sources:
  - https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/module-summary.html
  - https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.Builder.html
  - https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html
  - https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpRequest.Builder.html
  - https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpResponse.BodySubscribers.html
- Redirects: the default policy is `NEVER`.
- Authentication: no authenticator is set by default, and a request that sets its own `Authorization` header is not retried for authentication.
- Retry properties:
  - `jdk.httpclient.enableAllMethodRetry` (default `false`) permits automatic retry of non-idempotent requests.
  - `jdk.httpclient.disableRetryConnect` (default `false`) allows retries of connection failures.
  - `jdk.httpclient.redirects.retrylimit` (default 5) bounds attempts "when redirected or any failure occurs".
  - The documentation does not define which failures are retried. The safety of a `POST` is therefore proven by test, not assumed.
- `jdk.internal.httpclient.disableHostnameVerification` disables hostname verification. It is meant for testing only.
- Body size: `BodySubscribers.limiting(downstream, capacity)` (since 25) signals an `IOException` and cancels the subscription once the capacity is exceeded.
- Timeouts:
  - `HttpRequest.Builder.timeout` does not say whether it covers the body, so the adapter adds its own total deadline.
  - `connectTimeout` has no effect on a reused connection.

## Goals / Non-Goals

**Goals:**
- One port whose outcomes M5 can persist and reconcile without knowing the provider.
- Identity by construction: opaque keys, a recorded order, and exact cardinality or key-set checks. No guessing.
- A fail-closed gate that production code cannot bypass, that only authorizes payloads it derived from the stored plan, whose permits are single-use, and that is unreachable for live dispatch from the M4 CLI.
- A transport that cannot be redirected, pointed at another host, downgraded or made to replay a billable request.
- Every contract statement above proven offline against WireMock fixtures, and optionally once live with synthetic data on the owner's explicit authorization.

**Non-Goals:**
- Choosing the default provider (M7 benchmark), cost reconciliation against bills, persistent permits and reservations, and reconciliation of `AMBIGUOUS` outcomes (M5).
- Optimizing the DeepL request count, for example by sending flattened paths instead of `context`. That is a benchmark question (M7, `docs/translation-strategies.md`).
- DeepSeek, Google Translate or other adapters, a semantic verifier, a request cache and any database migration.

## Decisions

### D1 — Packages and ports

| Package | Contents |
|---|---|
| `domain.provider` | `RequestItem` (key, effective input ID, unit fields, glossary, hints, omitted hints, glossary entries not applied), `ProviderRequest` (deterministic request ID), `PreparedRequest` (immutable body bytes, prepared-payload digest, operation, destination, size figures), `ProviderOutcome` (sealed: `Translated` or `Failed` with `FailureKind`, reason and `BillingCertainty`), `ProviderUsage`, the settings records per provider, `SettingsFingerprint`, `Destination`, `Operation`, `DispatchPermit`, `ConsumedPermit`, `BudgetReservation`, `OptIn`, `GateRefusal`, `VerifiedGlossary` |
| `application.provider` | outbound ports `TranslationProvider` (`prepare`, `send`), `DeepLGlossaries` (`list`, `entries`, `create`), `ProviderSettingsReader`, `CredentialSource` (`present(provider)`; it never returns the value to the application), `ReservationLedger`, `DestinationPolicy` and `Clock`; services `RequestBuilder`, `DispatchGate`, `PermitRegistry`, `DispatchService`, `GlossaryResolver`, `ProviderPreviewService`, `ProviderCatalog` |
| `adapter.out.mock` | the deterministic mock |
| `adapter.out.deepl` | translate and glossary clients |
| `adapter.out.openai` | Responses client |
| `adapter.out.http` | the shared, hardened `HttpTransport`, its classification and the production `OfficialDestinations` policy |
| `adapter.out.environment` | credential lookup from environment variables |
| `adapter.out.filesystem` | settings reader, next to `JsonProfileReader` |
| `adapter.in.cli` | `ProviderCommand` and `ProviderRenderer` |

The dispatch flow:
1. `DispatchGate.authorize` returns an `Authorized` pair of a `PreparedRequest` and a `DispatchPermit`. Only the gate can construct that pair.
2. `DispatchService.dispatch(authorized)` consumes the permit through `PermitRegistry` and gets a `ConsumedPermit`.
3. It checks the expiry and revalidates through the gate.
4. It calls `TranslationProvider.send(prepared, consumedPermit)`.
5. The adapter checks the binding and the destination, and only then reads the credential and transmits once.

New ArchUnit rules, each with a non-vacuity check:
- `DispatchPermit` and `Authorized` are created only by `DispatchGate`, and `ConsumedPermit` only by `PermitRegistry`.
- `VerifiedGlossary` is created only by `GlossaryResolver`.
- `java.net.http` is used only in `adapter.out.http`, `adapter.out.deepl` and `adapter.out.openai`.
- `adapter.out.mock` uses no network API.
- `System.getenv` is used only in `adapter.out.environment`.
- The only production implementation of `DestinationPolicy` is `OfficialDestinations`, and the only production implementation of `CredentialSource` reads the environment.
- Production code does not use `javax.net.ssl.TrustManager`, `HostnameVerifier`, `SSLContext.init` or `HttpClient.Builder.sslContext`.

*Alternative rejected:* one adapter method `translate(request)` with the gate inside each adapter. That duplicates the gate, and a gate inside an adapter cannot be tested independently of HTTP.

### D2 — Request building

`RequestBuilder` reads the stored plan's `PROVIDER` items in plan order and keeps the first occurrence of each effective input. For every plan item it records which request item carries it.

It keeps only the items whose remote translation was `ELIGIBLE` when the plan was stored (the plan's pinned, planning-time eligibility). Other items are reported with their stored reason and never built. It does **not** filter by current rights, hint evidence or glossary approval: grouping, request IDs and keys depend only on the immutable stored plan and the settings, so a request keeps its ID between preview and authorization. Current authorization is evaluated separately for each request: the gate refuses a permit with the failing reasons (D9 conditions 2–3, read now), and the preview marks the request not eligible with the same reasons (D10). A right withdrawn after planning therefore gives `EXTERNAL_PROCESSING_NOT_PERMITTED`, never a bare `UNKNOWN_REQUEST`.

*Accepted deviation (implementation review, 2026-12-14).* The first revision of D2 filtered by current rights before grouping. That renumbers requests whenever a right, evidence or approval changes between preview and authorization, so a permit request would fail as `UNKNOWN_REQUEST` instead of naming the actual reason. The owner accepted building from the stored plan with separate current-authorization checks. Safety is unchanged: nothing is authorized unless the current conditions pass, and an unpermitted snapshot previews 0 eligible requests.

It groups by the provider's grouping key:
- DeepL: language pair, verbatim ancestor chain and transmittable glossary set.
- OpenAI and mock: language pair.

It splits each group into requests by the provider's limits:
- DeepL: at most 50 texts, and at most 128 KiB serialized including a fixed 96-byte `glossary_id` allowance when the group has a glossary.
- OpenAI: at most the configured items (hard cap 500, well below the 5,000-property schema limit) and at most the configured body size.

Groups are taken in the order of their first item.

An item that alone exceeds a limit is `OVERSIZED` and is never truncated.

Keys are `k1`…`kN` in request order. They carry no information beyond position, and the key-to-effective-input mapping is part of `ProviderRequest`.

Request IDs are `rq-id-v1`: the first 32 hex digits of SHA-256 over the plan digest, provider, settings fingerprint and the request's ordinal. The build is deterministic, so the gate can rebuild a request from the plan and find it by ID (D9).

**Payload identity.** The item keeps its effective-input ID. The prepared request gets `pp-digest-v1`: SHA-256 over the provider, operation, destination path and exact body bytes. Hints omitted for DeepL and glossary entries not applied are counted per item. No cache keys either identity.

### D3 — DeepL translate mapping

**Body (`deepl-translate-v1`):**
- `text`: the source texts in key order.
- `source_lang`: `EN` or `DE` from the unit; `target_lang`: `RU`.
- `context`: the ancestor texts root to parent joined with `\n` (`deepl-context-v1`), omitted for flat paths.
- `split_sentences` `"0"`, because labels are single phrases; `preserve_formatting` `true`; `show_billed_characters` `true`.
- `model_type`: from settings (required: `quality_optimized` or `prefer_quality_optimized`).
- `glossary_id`: only from a `VerifiedGlossary` (D4).
- No `tag_handling`, so markup-like source text is plain data.

**Final size.** `prepare` serializes the final body, including `glossary_id`, and checks it against both limits. Over a limit it gives `NOT_SENT` `REQUEST_TOO_LARGE`, never a truncated request.

**Mapping.** `translations[i]` maps to `k(i+1)`. If the size differs from the number of texts, the outcome is `CARDINALITY_MISMATCH`. A `detected_source_language` different from the requested one is recorded as a per-item warning.

**Usage.** `billed_characters` and the `model_type_used` values. If `billed_characters` differs from the code points of the texts, a discrepancy is recorded and the outcome still succeeds.

**Status mapping.** Per the spec, plus `X-Trace-ID` on every failure.

*Alternative rejected:* sending each item's path as one text, which makes DeepL translate the ancestors too and bills them. It may help quality and halve the request count, but it is a strategy for M7 to benchmark, not a contract choice.

### D4 — DeepL glossary resolution

**Entry set.** The entry set of a request is its transmitted entries still approved at dispatch time (D9), as canonical TSV lines sorted by source term. The content digest is `deepl-glossary-v2`: SHA-256 over the source language, target language and TSV. The derived name is `repertory-` plus the first 32 hex digits of that digest. The name only narrows the lookup. It never proves content, because DeepL glossaries are mutable and names are not documented as unique.

**Unrepresentable sets.** The set cannot become a glossary when:
- a term is empty, has leading or trailing whitespace, contains a control character or a Unicode line or paragraph separator, or exceeds 1,024 UTF-8 bytes: cause `INVALID_TERM`
- one source term repeats: cause `DUPLICATE_SOURCE_TERM`
- the TSV exceeds 10 MiB: cause `GLOSSARY_TOO_LARGE`
- the pair is not in the adapter's pinned glossary pairs (EN→RU, DE→RU as verified): cause `LANGUAGE_PAIR_UNSUPPORTED`

No call to `/v3/languages` is made, which removes one external operation. A newly supported pair needs a contract update.

Such requests are sent without `glossary_id`, and their items record `GLOSSARY_NOT_APPLIED`.

**Resolution (`GlossaryResolver`), each step under its own single-use permit:**
1. `GLOSSARY_LOOKUP`: one `GET /v3/glossaries`. Select the candidates whose name equals the derived name and that have exactly one dictionary for the request's language pair.
2. For each candidate, up to `maxGlossaryCandidates` (default 3): `GLOSSARY_ENTRIES`, a `GET /v3/glossaries/{id}/entries` for the pair. Parse the TSV strictly and compare the pairs exactly with the expected set.
3. Exactly one equal candidate gives a `VerifiedGlossary` (glossary ID, pair, content digest, verification time), which is reused.
4. Candidates that exist but none equal, several equal, or more candidates than the maximum: refuse with `GLOSSARY_CONFLICT`. The resolver never picks one and never creates a second glossary with the same name. The owner resolves the conflict manually.
5. No candidate: `GLOSSARY_CREATE`, a `POST /v3/glossaries` with one dictionary and `entries_format` `tsv`. It needs a create permit whose opt-in names `GLOSSARY_CREATE` and whose payload digest covers the creation body. The `201` response's pair and entry count must match before the ID becomes a `VerifiedGlossary`.

**Serialized resolution.** Resolutions of the same entry set (the same derived name) are serialized in the process by a lock per derived name, held from the lookup through any creation. A second concurrent resolution therefore runs its lookup only after the first one finished, and finds the glossary the first one created instead of creating another. A lookup permit that expired while waiting is replaced by a new one before anything is sent. Holding the lock during HTTP is acceptable because no SQLite transaction is involved.

**Uncertain creation.** A creation may have succeeded without the resolver being able to confirm it:
- a timeout, a reset after sending or a `5xx`: `AMBIGUOUS` (`GLOSSARY_CREATE_UNCERTAIN`)
- a successful status with an invalid body, or a `2xx` other than `201`: also `AMBIGUOUS` (`GLOSSARY_CREATE_UNCERTAIN`), because the glossary may exist
- a `201` whose pair or entry count does not match: `GLOSSARY_MISMATCH`

After any transmitted creation that was not definitively refused (refused before sending, `4xx`, rate limit or glossary limit), including a confirmed success, the resolver keeps the derived name claimed for the life of the process. It never posts that creation again, and refuses later creations with `GLOSSARY_CREATE_UNRESOLVED`. A later lookup that finds exactly one content-equal glossary may still reuse it. Whether to create again is M5's persistent reconciliation decision.

**Authorization.**
- Lookup and entry permits need rights, opt-in (`GLOSSARY_LOOKUP` or `GLOSSARY_ENTRIES`) and a credential. They send no source data except the language-pair query.
- Create permits additionally need the glossary entries to be still approved.
- No glossary operation is priced by DeepL's documentation, so none needs a reservation. All of them are counted in the outcome.

**Error mapping.** `456` gives `QUOTA_EXHAUSTED` `GLOSSARY_LIMIT`. Everything else is as for translation.

**Residual race.** DeepL glossaries can be edited between verification and translation. The `VerifiedGlossary` is valid only within the translation permit's time-to-live, and verification runs once per resolution. Docs warn the owner not to edit `repertory-*` glossaries.

**Preview.** Offline preview lists required glossaries as `UNRESOLVED` with pair, entry count, content digest and derived name. It performs no lookup and reports no ID.

Glossaries are never edited or deleted in M4. Docs explain manual deletion.

*Alternative rejected:* trusting the derived name and entry count, as in the first proposal. A mutable glossary can keep its name and count while its targets change.

*Alternative rejected:* one glossary per plan holding all entries. Context-scoped entries can map one source term to different targets, which one DeepL dictionary cannot hold.

### D5 — OpenAI Responses mapping

**Body (`openai-responses-v1`):**
- `model`: required, from settings.
- `store` `false`, `service_tier` `"default"`, no `tools`, `max_output_tokens` (required, from settings).
- `instructions`: the versioned prompt `oa-translate-v1`, a classpath resource whose SHA-256 is in the fingerprint.
- `input`: one user message whose content is a JSON document: `{"sourceLanguage","targetLanguage","items":[{"key","source","context":[...],"glossary":[{"source","target"}],"hints":[...]}]}`.
- `text.format`: `{type: json_schema, name: "translations", strict: true, schema: {type: object, properties: {k1: {type: string}, ...}, required: [k1, ...], additionalProperties: false}}`.
- Optional settings (`reasoning.effort`, `temperature`) are sent only when configured and are fingerprinted.
- Header `X-Client-Request-Id` set to the request ID.

`service_tier` is pinned to `default` because tier prices differ. Leaving it out would resolve to the project's setting, which could be a premium tier. A configured `serviceTier` other than `default` is rejected with exit code 3. A response `service_tier` other than `default` is recorded as the discrepancy `SERVICE_TIER_MISMATCH`.

*Deferred by owner decision (2026-12-13):* the `flex` tier costs about half the standard price but is slower and can be refused under load. Supporting it needs a service-tier field on `TOKEN` price roles in the estimate profile, which changes the M3 `cost-estimation` capability. It also needs a gate match on that tier, treating a reply served at another tier as a mismatch, and mapping flex's documented uncharged `429` to `RATE_LIMITED`. A later change adds all of that together. The `serviceTier` settings field already exists for it.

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

**Usage.** Input tokens, cached tokens, output tokens, reasoning tokens (part of output), the response `id`, `model`, `service_tier` and `x-request-id`.

**Retention.** `store: false` disables application-state storage only. Abuse-monitoring logs (up to 30 days by default) and Zero Data Retention (prior approval) are stated separately in `provider list` and the docs. Nothing claims that OpenAI keeps no copy.

*Alternative rejected:* an array of `{key, translation}` objects. A strict schema cannot require each key exactly once in an array, while required object properties can.

### D6 — HTTP transport and outcome classification

**`HttpTransport`** (in `adapter.out.http`) is shared by both network adapters:
- **Client.** It builds its own `HttpClient` with:
  - `version(HTTP_1_1)`, which excludes HTTP/2 stream-level replay paths
  - `followRedirects(NEVER)`
  - `proxy(HttpClient.Builder.NO_PROXY)`
  - no authenticator
  - the default `SSLContext`
  - the connect timeout from settings
- **JVM checks.** Before each transmission it returns `NOT_SENT` `TRANSPORT_UNSAFE` when `jdk.httpclient.enableAllMethodRetry` is set to anything but `false`, or when `jdk.internal.httpclient.disableHostnameVerification` is present. The check runs before the credential is read.
- **Order of checks in `send`.**
  1. Recompute the payload digest from the bytes and compare it, with the provider, operation, destination and fingerprint, against the `ConsumedPermit` (`PERMIT_BINDING_MISMATCH`).
  2. Claim the `ConsumedPermit`'s single transmission attempt with an atomic compare-and-set (`PERMIT_ALREADY_USED`). A consumed permit therefore authorizes at most one exchange, even when it is presented to the adapter directly, again or from several threads. The claim is never released, whatever follows.
  3. `DestinationPolicy.allows(destination)` (`UNTRUSTED_DESTINATION`).
  4. The transport safety check.
  5. Read the credential.
  6. Build the request with the credential header and send once.
- **Destinations.**
  - `OfficialDestinations` allows only `https` on port 443 to `api.deepl.com` or `api-free.deepl.com` (chosen by the settings' `plan`) with paths `/v2/translate`, `/v3/glossaries` and `/v3/glossaries/{id}/entries`, and `api.openai.com` with `/v1/responses`.
  - Settings have no `baseUrl`. WireMock tests inject a loopback `DestinationPolicy` and stub `CredentialSource` from `src/test`.
- **Body.** The response body is read with `BodySubscribers.limiting(ofByteArray(), responseCapBytes)` (cap at most 8 MiB). An overflow gives `INVALID_OUTPUT` `RESPONSE_TOO_LARGE`.
- **Deadline.** The total deadline covers headers and body. It is not applied with `orTimeout` on the `sendAsync` future itself: `orTimeout` completes that same future exceptionally, so a later `cancel(true)` has no effect and the exchange keeps receiving the body.
  - The adapter keeps a reference to the pending `exchange` future returned by `sendAsync` and waits on a separate deadline wrapper, such as `exchange.copy().orTimeout(totalDeadline)` or a deadline task on an injected scheduler.
  - When the wrapper expires, the adapter calls `exchange.cancel(true)` on the still-pending exchange future, so the HTTP exchange and its body subscription stop and no connection or background work outlives the deadline. The outcome is `AMBIGUOUS`.
  - `HttpRequest.timeout` is also set, because its scope is not documented.
  - Cancellation is proven by test, not assumed (see Testing).

| Condition | Outcome | Billing certainty |
|---|---|---|
| Refused by dispatch (permit, destination, transport, size) | `NOT_SENT` | `NOT_TRANSMITTED` |
| `ConnectException`, `HttpConnectTimeoutException` or unresolved host on a new connection | `NOT_SENT` | `NOT_TRANSMITTED` |
| Any other `IOException`, a TLS failure or a timeout after the connection exists | `AMBIGUOUS` | `UNKNOWN` |
| `3xx` | `REJECTED` `UNEXPECTED_REDIRECT`, `Location` neither followed nor logged | `UNKNOWN` |
| Other HTTP statuses | per each provider spec | `USAGE_REPORTED` if usage present, else `UNKNOWN` |

The classification records what happened. Billing certainty records only what can be proven. A refusal status is never taken as proof of no charge.

`Retry-After` is parsed in its delta-seconds and HTTP-date forms. One HTTP request per `send`; no application-level retry.

**Retry evidence.** The JDK documentation does not list which failures it retries. WireMock tests therefore prove:
- one recorded request after a connection reset once the full `POST` was read
- one recorded request after a stale keep-alive connection
- no request when `enableAllMethodRetry=true`, run in a forked JVM
- one recorded request and none at the redirect target for a `307`

These tests run on JDK 25 in the default build.

### D7 — Mock provider

**Output.** Each translation is `MOCK[ru]: ` followed by the source text with its code points reversed (`mock-v1`). This is deterministic, obviously not Russian, and depends only on the item.

**Usage.**
- billed characters: the source code points
- input tokens: `ceil(bytes / 4)`
- output tokens: `ceil(output bytes / 4)`

The mock keeps no request cache: every request is computed again.

**Faults** (configurable in tests only, through a constructor that `bootstrap` never calls): drop, duplicate or reorder an item, empty text, a typed failure, or a delay.

### D8 — Provider settings and fingerprint

The format is `repertory-provider-settings`, version 1. It is read strictly like the estimate profile: no byte-order mark, no duplicate or unknown fields, at most 1 MiB.

| Section | Fields |
|---|---|
| `dispatch` | `permitTtlSeconds` (1–300, default 60) |
| `deepl` | `plan` (`PRO` or `FREE`, which selects the official host); `modelType`; `maxTextsPerRequest` (≤ 50); `maxRequestBytes` (≤ 131,072); `glossaries` (`true` or `false`); `maxGlossaryCandidates` (1–10, default 3); `connectTimeoutSeconds`; `requestTimeoutSeconds`; `totalDeadlineSeconds`; `responseCapBytes` (≤ 8 MiB) |
| `openai` | `model` (required); `maxOutputTokens` (required, ≥ 16); `maxItemsPerRequest` (≤ 500); `maxRequestBytes`; `requestOverheadTokens` (for the reservation estimate); optional `reasoningEffort` and `temperature`; `serviceTier` (only `default`, the default); `connectTimeoutSeconds`; `requestTimeoutSeconds`; `totalDeadlineSeconds`; `responseCapBytes` (≤ 8 MiB) |
| `mock` | no fields |

There is no `baseUrl` field, so strict parsing rejects one as unknown. Any field named like a credential (`apiKey`, `key`, `token`, `secret`, `authorization`, matched case-insensitively) is rejected without echoing its value.

**Fingerprint.** `CanonicalEncoder` SHA-256 over:
- the provider name and adapter contract version
- the context, glossary, prompt and schema rule versions
- the prompt resource SHA-256
- the resolved official destination
- every setting of the provider's section and the `dispatch` section, including timeouts, deadline, response cap, glossary candidate limit and permit time-to-live, because they change a request, its validation or its outcome classification

Credentials are excluded. M5 records the fingerprint and contract version in run metadata.

### D9 — Dispatch gate

`DispatchGate.authorize(AuthorizationRequest)` takes a plan ID, the expected plan digest, provider, operation, request ID, settings, opt-in, reservation ID, an optional caller-prepared request and, for DeepL translation with a glossary, a `VerifiedGlossary`. It evaluates every condition and returns either `Authorized(prepared, permit)` or a refusal listing all failures:
1. **Provenance.**
   - Load the stored plan. The stored digest must equal the expected one, otherwise `PLAN_DIGEST_MISMATCH`.
   - Rebuild with `RequestBuilder` under the given settings. The request ID must be one the build produces, otherwise `UNKNOWN_REQUEST`.
   - Prepare it with the adapter's deterministic `prepare`, or for glossary operations build the operation request from the request's entry set.
   - A caller-prepared request must have the same payload digest, otherwise `PAYLOAD_PROVENANCE_MISMATCH`.
   - A supplied `VerifiedGlossary` must match the request's content digest and pair, and must be within the time-to-live.
2. **Plan mode.** The plan is not memory-only.
3. **Rights and items.**
   - The snapshot's current `externalProcessing` is `PERMITTED`.
   - Every item is a `PROVIDER` item with remote translation `ELIGIBLE` under the current right.
   - Every transmitted hint is still supported by active evidence whose entries currently permit external processing (the `tm-hint-v1` rule, re-evaluated now).
   - Every transmitted glossary entry is still approved.
   - All of this is read now, not taken from the plan.
4. **Opt-in.** An `OptIn(provider, planId, planDigest, operations)` covers the operation.
5. **Credential.** `CredentialSource.present(provider)` is true.
6. **Price role** (billable sends only). The plan's translation role provider equals the provider. Its model equals the OpenAI model or the DeepL model type. Its unit is `CHARACTER` for DeepL and `TOKEN` for OpenAI. The OpenAI service tier is `default`. Otherwise `PRICE_PROFILE_MISMATCH`.
7. **Reservation estimate** (billable only).
   - DeepL: code points of `text` × the price per million.
   - OpenAI: (body UTF-8 bytes + `requestOverheadTokens`) × the input price per million + `maxOutputTokens` × the output price per million.
   - Checked arithmetic, rounded up to scale 6. `COST_UNKNOWN` when a price or assumption is missing; `COST_OVERFLOW` on overflow.
8. **Reservation** (billable only). `ReservationLedger.consume(reservationId, scope, currency, amount)` succeeds atomically. The scope is plan ID and digest, provider and `TRANSLATE`. It runs last, so a refused permit never consumes anything. The in-memory ledger uses compare-and-set on the unused amount.

**The estimate is not a billing bound.** It assumes:
- byte-level BPE tokenizers emit at least one byte per token, so tokens ≤ bytes
- the per-request overhead covers message framing
- `max_output_tokens` caps visible and reasoning output together
- the standard tier at the uncached input price

These are documented assumptions, not provider guarantees. The real bill can differ, for example through tier changes or undocumented framing. M5 reconciles reported usage.

**Permit.**
- The permit binds plan ID and digest, snapshot ID, operation, provider, destination, fingerprint, request ID, payload digest, reservation ID and amount, and expiry (the injected `Clock` plus `permitTtlSeconds`).
- `PermitRegistry` keeps issued permits and marks one consumed with an atomic compare-and-set. An unknown permit gives `NO_PERMIT`; a consumed one gives `PERMIT_ALREADY_USED`. A permit stays consumed whatever follows, including `AMBIGUOUS`.
- The resulting `ConsumedPermit` carries its own one-shot transmission claim, which the transport takes at the final transmission boundary (D6). Single use is thus enforced twice: once when the `DispatchPermit` is consumed and once when bytes are about to leave. Replaying the `ConsumedPermit` directly against an adapter gives `NOT_SENT` `PERMIT_ALREADY_USED` without a second HTTP exchange. Expiry, provenance and send-time revalidation stay in `DispatchService`, before the adapter is called.
- `DispatchService` then rejects expiry (`PERMIT_EXPIRED`), and re-evaluates conditions 2–5 (`AUTHORIZATION_STALE` with the failing reasons).
- The reservation amount of an unsent permit stays consumed. Releasing it is M5's accounting.

**Freshness.** Rights can change between authorization and send. Send-time revalidation narrows that window to the instant before the credential is read. It cannot close it: a change after that instant applies to the next permit.

M4 ships the `ReservationLedger` port but no production implementation, and no production code constructs an `OptIn`, so live dispatch cannot occur from the CLI. Tests and the smoke IT provide in-memory implementations.

### D10 — CLI

**`provider list [--settings <file>] [--json]`.** Shows each provider's name, contract version, verified date, rule versions, official destinations, the OpenAI retention statement and, with settings, its fingerprint. It reads no credential, so the output cannot reveal whether a key is set.

**`provider preview --plan <id> --provider mock|deepl|openai [--settings <file>] [--json|--jsonl] [--show-payload]`.** Opens the workspace read-only, without the lock, like `plan show`. It runs `RequestBuilder` and `prepare` without `send`, and reports the counts from the specs.

- It applies D9 conditions 2–3 and the price-role check (condition 6) only. Opt-in, credential and reservation are runtime concerns.
- It reports the recorded snapshot right and the eligible request count. For an unpermitted snapshot that count is 0. The plan's hypothetical M3 request estimate is never shown as dispatchable.
- It lists required glossaries as `UNRESOLVED` with no ID and performs no glossary call.
- The default settings come from built-in defaults for `mock`. `deepl` and `openai` require `--settings`; without it the command exits 2 and names the option.
- Exit codes: 0 for success; 2 for a missing plan, an unknown provider or missing settings; 3 for invalid settings.

### D11 — Tests

**Unit tests.**
- `RequestBuilder`: grouping, limits, oversized items, dedupe, deterministic request IDs, the glossary allowance, and payload identity.
- Keys, the fingerprint (including timeouts) and the settings reader (including `baseUrl` and `serviceTier` rejection).
- Defensive copies in `PreparedRequest`.
- The gate:
  - each condition alone and all together
  - provenance, unknown request and plan digest
  - price-role mismatch
  - reservation scope
  - the reservation left untouched on refusal
  - the cost arithmetic of the spec
  - concurrent consumption
- `PermitRegistry` single use, both sequential and with 16 concurrent threads.
- Expiry with a fixed `Clock`, and send-time revalidation.
- Mock determinism and faults.

**WireMock contract tests, one class per provider plus one for the transport.**
- Request bodies are checked byte-for-byte against fixtures: field names, `store: false`, `service_tier`, no tools, schema keys.
- Every status and error-code mapping, billing certainty, `Retry-After`, `X-Trace-ID` and `x-request-id`.
- Timeouts before and after connect, a slow body past the total deadline (the test also checks that the exchange is cancelled: the server sees the connection close and the client receives no body chunks after the deadline), connection reset after the full request, a stale keep-alive connection, an oversized streamed body stopped early, malformed JSON, a duplicate key, refusal, incomplete, wrong cardinality and empty text.
- `307` not followed. An untrusted destination with zero credential reads. `enableAllMethodRetry` and `disableHostnameVerification` refusals, run in a forked surefire execution with those properties.
- Permit replay after `REJECTED` and after `AMBIGUOUS`, and concurrent replay, both through `DispatchService` and with a `ConsumedPermit` presented directly to the adapter. In each case the stub records exactly one request.
- Injection-like source text sent verbatim, with unchanged instructions and schema.
- Glossaries:
  - content-verified reuse
  - same name and count with different content
  - too many candidates
  - creation under its own permit
  - lookup permit refused for creation
  - ambiguous creation and no blind recreation
  - an invalid successful or mismatching creation response, and no recreation
  - concurrent resolutions of the same entry set: exactly one creation request
  - a creation refused with `400` may be attempted again
  - `456`
  - the final size after resolution
- Debug logging captured and asserted free of payload text and keys.

**Offline evidence.**
- `provider preview` against the M3 synthetic plan fixture (`plan-tree.jsonl`) imported with `external-processing=permitted`.
- With the owner's opt-in, the same against the real Synthesis workspace, read-only. Its recorded right stays `UNKNOWN`, so it must show 0 eligible requests. That proves the real data stays blocked. Its hypothetical M3 workload (at least 22,205 DeepL requests) is reported separately as an estimate only.

**`ProviderLiveSmokeIT`** (failsafe; optional):
- **Enablement.** It runs only when `-Drepertory.provider.live=<deepl|openai>`, `-Drepertory.provider.live.authorized=true`, the key environment variable and `-Drepertory.provider.live.budget=<CUR>:<amount>` are all set. Credentials alone never enable it.
- **Owner authorization.** The owner sets the authorization property for a specific run after explicitly authorizing paid external requests. Agents never set it themselves.
- **Budget.** The budget must not exceed a compiled cap of 0.10 in the given currency, and the test sends at most 2 translation requests per provider. It performs no glossary creation.
- **Fixture.**
  - The input is the fixed synthetic 4-label JSONL tree (EN and DE) packaged under `src/test/resources/providers/`, loaded from the classpath and checked against a pinned SHA-256.
  - It accepts no path, dataset or workspace property.
  - It imports the tree with `external-processing=permitted` into a temporary workspace, plans it, builds requests, uses an in-memory ledger and an `OptIn` built in the test, and sends through the real gate, registry and adapters with `OfficialDestinations`.
- **Assertions.** The outcome type, cardinality or key set, usage fields and fingerprint.
- **Output.** Counts, usage, model or model type, and the verified date. Output text is printed only for the synthetic labels.
- **Status.** It is not part of `./mvnw verify` and not required to complete M4.

### D12 — Documentation

The new `docs/translation-providers.md` covers:
- contracts, their verification date and the source URLs listed above
- the settings file and fingerprint
- trusted destinations and transport rules
- gate conditions, permit binding, single use and freshness
- the outcome table with billing certainty
- capability gaps
- DeepL request-count implications, labeled hypothetical for the real plan
- the reservation-estimate assumptions
- OpenAI retention
- the optional smoke-test procedure and its authorization rule
- glossary conflict handling and cleanup

Updates elsewhere:
- README: a status section for M4 and the `provider` commands
- `docs/architecture.md`: package list, the two-phase port, the gate and the permit registry
- `docs/roadmap.md`: links
- `examples/provider-settings.example.json`: placeholders, no keys
- example estimate profile: translation `billedComponents` becomes `["SOURCE"]`

## Risks / Trade-offs

- **Provider APIs drift after 2026-12-13.** → Contract versions, verified dates, source URLs and fingerprints are explicit. The optional smoke IT re-checks on demand. Fixtures cite the documentation they encode.
- **About 22k DeepL requests if the real plan were ever permitted.** → This is a hypothetical M3 estimate and is labeled as such. M5 concurrency and the M7 strategy choice address it. M4 does not optimize.
- **The OpenAI reservation estimate overestimates input tokens 3–4×, so reservations look expensive. It is still not a billing guarantee.** → It is labeled as a conservative reservation estimate with stated assumptions. M5 releases unused reservation after reconciling reported usage. A tighter estimate needs a tokenizer, which is out of scope.
- **`INVALID_OUTPUT`, `REJECTED` and `AMBIGUOUS` may be billed.** → Billing certainty is `UNKNOWN` unless usage is reported. `AMBIGUOUS` carries the request ID for reconciliation. Retry policy is M5's.
- **Rebuilding the plan per request may be quadratic at real Synthesis scale.** The gate rebuilds the full request set and re-evaluates every memory hint for each authorization and revalidation, which is O(requests × items) for a dispatch run (about 22k DeepL requests over 55k items if rights were ever permitted). → Accepted for M4, which never dispatches from the CLI. M5 backlog: use an immutable execution context built once from the stored plan, with targeted current-authorization checks per request. M4 does not optimize this.
- **In-memory single use does not survive a crash.** → Accepted for M4, because no production path dispatches. M5 persists permits and reconciles.
- **Rights or glossaries can change after send-time revalidation.** → The window is the time between revalidation and the first byte. Glossary content can be edited remotely. Both are documented, and the permit time-to-live bounds them.
- **The JDK's retry rules are not fully documented.** → HTTP/1.1, the property guards and the replay tests on JDK 25 prove the behavior that is relied on. A JDK upgrade reruns them.
- **Strict structured outputs depend on model support.** → Validation never trusts the schema: the key set, duplicates and emptiness are always checked.
- **Prompt injection through source labels.** → No tools, `store: false`, data-only framing, constant instructions and schema, and structural validation. Semantic manipulation that passes validation is an M6 quality concern, noted in the docs.
- **DeepL glossaries accumulate in the owner's account (up to 1,000).** → They are reused only after a content check. Conflicts stop cleanly. The deletion procedure is documented, and `456` stops cleanly.
- **Hints are not sent to DeepL, so DeepL and OpenAI translate different inputs.** → `HINTS_NOT_SUPPORTED` is recorded per item, so M7 compares them fairly.
- **Test fixtures could leak real data.** → Fixtures are synthetic only. Gitleaks and the existing no-real-data rules apply.

## Migration Plan

No schema migration and no stored-data change. The new CLI group is additive. Rollback is reverting the change. The example profile correction only changes fictitious example output; documentation notes the difference.

## Open Questions

- **DeepL 50-text cap.** The fetched translate reference states only the 128 KiB request limit. The adapter keeps 50 as a conservative cap. Task 9.3 re-checks it, and the optional smoke IT records observed behavior. A higher documented cap would not change the specs, because the cap stays configurable downward.
- **DeepL Free request size.** One DeepL page lists a lower per-request character cap for Free plans in another product context. The adapter honors the configured `maxRequestBytes` and the 128 KiB API limit.
- **DeepL `456` on glossary endpoints.** The general guidance (quota) and the glossary endpoint description (too many recent requests) differ. M4 maps it to `QUOTA_EXHAUSTED` `GLOSSARY_LIMIT`, never retries it, and leaves the retry decision to M5.
- **OpenAI `X-Client-Request-Id`.** It is not reconfirmed in this revision's partial read of the reference. Task 9.3 re-checks it. If it is unsupported, the header is dropped. Correctness does not depend on it.
