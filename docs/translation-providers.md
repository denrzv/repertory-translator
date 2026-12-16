# Translation providers

M4 adds provider adapters for DeepL and the OpenAI Responses API, a deterministic mock, a dispatch gate with single-use permits, and the read-only `provider list` and `provider preview` commands. **No CLI command sends anything in M4.** M5 Lite adds sequential `run` commands with the persistent ledger and explicit opt-in; see [execution.md](execution.md). DeepL is the sole real MVP provider, the mock stays offline, the delivered OpenAI adapter remains dormant, external glossaries are disabled and there is no automatic retry. The M4 contracts and tests are retained. The M4 behavior is specified in `openspec/specs/` (`translation-providers`, `dispatch-authorization`, `deepl-provider`, `openai-provider` and the updated `cli-contract`); the change is archived at `openspec/changes/archive/2026-12-14-add-translation-providers`.

## Verified contracts

The adapter contracts were checked against the official documentation on **2026-12-13**. The three open points were re-checked on **2026-12-14** (see [Re-checked points](#re-checked-points)). Every adapter declares its contract version and that verification date. `provider list` shows both.

| Provider | Contract | Rule versions | Destination |
|---|---|---|---|
| `mock` | `mock-v1` | `mock-v1` | none; local only |
| `deepl` | `deepl-translate-v1` | `deepl-translate-v1`, `deepl-context-v1`, `deepl-glossary-v2`; plus `deepl-flat-context-v1` when `flatPathContext` is `true` | `https://api.deepl.com` (plan `PRO`) or `https://api-free.deepl.com` (plan `FREE`): `/v2/translate`, `/v3/glossaries` |
| `openai` | `openai-responses-v1` | `openai-responses-v1`, `oa-translate-v1` | `https://api.openai.com/v1/responses` |

**DeepL sources:**
- https://developers.deepl.com/api-reference/translate
- https://developers.deepl.com/api-reference/multilingual-glossaries
- https://developers.deepl.com/api-reference/openapi.yaml
- https://developers.deepl.com/docs/customize/managing-glossaries
- https://developers.deepl.com/docs/getting-started/your-first-api-request

**OpenAI sources:**
- https://developers.openai.com/api/reference/resources/responses/methods/create
- https://developers.openai.com/api/reference/overview
- https://developers.openai.com/api/docs/guides/your-data
- https://developers.openai.com/api/docs/guides/reasoning
- https://developers.openai.com/api/docs/pricing
- https://developers.openai.com/api/docs/guides/error-codes

### DeepL mapping

- **Request body.** `POST /v2/translate` with a JSON body carrying `text` (one per item, in order), `source_lang` (always sent, so no language detection happens), `target_lang` and `context`. The `context` value is the shared ancestor path; DeepL does not bill it. A flat-path unit has no ancestors and is sent without `context`, unless `flatPathContext` is `true`. In that case the request carries the fixed descriptive text of rule `deepl-flat-context-v1`: `Homeopathic repertory of symptoms, chapter "<first segment>". The entries are rubric headings listing a symptom and its details.` It is document content, not instructions: DeepL warns that prompt-style instructions in `context` do not work reliably. The first segment is the verbatim text before the first comma outside parentheses.
- **Other fields.** `split_sentences` `0`, `preserve_formatting` `true`, `show_billed_characters` `true`, the configured `model_type` and, only with a verified glossary, `glossary_id`.
- **Header.** `Authorization: DeepL-Auth-Key <key>`.
- **Request grouping.** Items share a request only when they have the same ancestor context and the same glossary entry set. With `flatPathContext`, flat-path items also need the same first segment. Hints have no channel; affected items record `HINTS_NOT_SUPPORTED`.
- **Response.** Translations are positional. Their count must equal the request's, and each text must be non-empty. `billed_characters` and `model_type_used` are kept, also when a translation's text fails validation. A billed count that differs from the sent code points is a usage discrepancy.

### DeepL glossaries

A request's transmitted entries form an entry set (`deepl-glossary-v2`): pairs sorted by source term, canonical TSV and a content digest over the language pair and TSV. The derived name is `repertory-` followed by the first 32 hex digits of the digest. That name is a lookup hint only, because DeepL glossaries are mutable and names are not unique.

`GlossaryResolver` uses one permit per operation:
1. **Lookup.** One `GLOSSARY_LOOKUP` request lists glossaries. Candidates are those with the derived name and exactly one dictionary for the pair. More than `maxGlossaryCandidates` gives `GLOSSARY_CONFLICT`.
2. **Comparison.** One `GLOSSARY_ENTRIES` request per candidate. The retrieved TSV is compared exactly, without trimming or case folding. Exactly one equal candidate is used. None or several give `GLOSSARY_CONFLICT`: the resolver never picks one.
3. **Creation.** Only when no candidate exists, under its own `GLOSSARY_CREATE` permit. The `201` reply must name the pair and the entry count, otherwise `GLOSSARY_MISMATCH`. A creation whose result cannot be confirmed (timeout, reset, `5xx`, or a successful status with an invalid body) gives `AMBIGUOUS` `GLOSSARY_CREATE_UNCERTAIN`. After any transmitted creation that was not definitively refused (`4xx`, rate limit, glossary limit or refused before sending), a confirmed one included, the derived name stays claimed for the process: later resolutions give `GLOSSARY_CREATE_UNRESOLVED` without posting again. A later lookup may still find and verify the glossary. M5 Lite execution disables external DeepL glossaries entirely: no `GLOSSARY_*` operation is dispatched, `glossary_resolution` stays inert, a request requiring one is refused rather than sent without it or with changed content, and persistent remote reconciliation is deferred.

Resolutions of the same entry set are serialized in the process, from the lookup through any creation, so concurrent resolutions never create the same glossary twice. A lookup permit that expired while waiting is replaced before anything is sent.
4. **Unrepresentable sets.** Sets with duplicate source terms, invalid terms (surrounding whitespace, control characters, over 1,024 bytes), over 10 MiB or a pair other than EN→RU and DE→RU are not sent as glossaries. Their entries record `GLOSSARY_NOT_APPLIED` with the cause.

**Conflicts and cleanup.** A `GLOSSARY_CONFLICT` means the account holds glossaries with the derived name whose content differs, or several with equal content. Inspect them in the DeepL account and delete the stale ones; the tool never deletes or edits a remote glossary. Glossary operations are treated as unpriced: counted, not reserved.

### OpenAI mapping

- **Request body.** The configured `model`, `store: false`, `service_tier: "default"`, no `tools`, the configured `max_output_tokens`, and the versioned instructions `oa-translate-v1`. The resource SHA-256 is part of the contract and the fingerprint.
- **Items.** One user message holds a JSON document with the language pair and each item's opaque key, source, ancestor context, transmitted glossary entries and hints.
- **Output format.** `text.format` is a strict `json_schema` that requires exactly the request's keys, each a string, with `additionalProperties: false`.
- **Optional settings.** `reasoning.effort` and `temperature` are sent only when configured.
- **Headers.** `Authorization: Bearer <key>` and `X-Client-Request-Id: <request ID>`.
- **Validation.** `status` must be `completed`; `incomplete` gives `INCOMPLETE`, with usage kept. `reasoning` items are ignored. There must be exactly one message with one `output_text`; a `refusal` gives `REFUSAL`. The text is parsed with duplicate-key detection (`MALFORMED_JSON`). The keys must be exactly the request keys (`KEY_SET_MISMATCH`), and values must be non-empty (`EMPTY_TRANSLATION`).
- **Usage.** Input, cached, output and reasoning tokens. Reasoning tokens are part of output tokens and are never added twice. Also kept: the response `id`, `model`, `service_tier` and the `x-request-id` header. A tier other than `default` is recorded as `SERVICE_TIER_MISMATCH`.

**Retention.** `store: false` disables only the Responses API's application-state storage. OpenAI keeps abuse-monitoring logs for up to 30 days by default. Zero Data Retention needs OpenAI's prior approval and is not assumed. Nothing in this tool claims that OpenAI keeps no copy of a request.

### Re-checked points

Re-checked on 2026-12-14 against the pages above; no point was contradicted, so adapters, fixtures and the design are unchanged.

| Point | Finding | Source |
|---|---|---|
| DeepL text count per request | Only the 128 KiB request size limit is documented ("within the request size limit (128KiB)"); no count, no `maxItems` on `text`. The configured cap of at most 50 stays a conservative limit. | translate reference, openapi.yaml |
| DeepL `456` on glossary endpoints | `POST /v3/glossaries` documents `456` as "Too many requests were made to the glossary endpoints recently", while the general guidance says `456` means the account quota is exhausted and must not be retried. M4 maps glossary `456` to `QUOTA_EXHAUSTED` with reason `GLOSSARY_LIMIT` and never retries it. | multilingual-glossaries reference, translate reference |
| OpenAI `X-Client-Request-Id` | Documented as a client-supplied identifier, ASCII only, at most 512 characters, logged by OpenAI for supported endpoints including Responses; an invalid value fails with `400`. The 32-hex request ID complies. | API reference overview |

## Settings

Provider settings come from a local file in the format `repertory-provider-settings`, version 1. [`examples/provider-settings.example.json`](../examples/provider-settings.example.json) shows every field with placeholder values.

The file is read like the estimate profile:
- at most 1 MiB, with no byte-order mark
- no duplicate or unknown field, and no wrong type; decimals are strings
- a `baseUrl` field is rejected as unknown, because destinations are fixed

A field named like a credential (such as `apiKey`, `key`, `token`, `secret` or `authorization`) is rejected without echoing its value. An invalid file exits with code 3.

| Section | Fields (default) |
|---|---|
| `dispatch` | `permitTtlSeconds` 1–300 (60); `minIntervalMillis` 0–60000 (0). When positive, runs start each external transmission at least that long after the previous one completed. The wait happens outside transactions, nothing is retried, and the setting is left out of the canonical settings when 0. DeepL Free returned `429` after about 74 quick requests, so use about 1000 for it. |
| `deepl` | `plan` `PRO` or `FREE` (required); `modelType` `quality_optimized` or `prefer_quality_optimized` (required); `maxTextsPerRequest` 1–50 (50); `maxRequestBytes` ≤ 131,072 (131,072); `glossaries` (`false`); `flatPathContext` (`false`): send the flat-path chapter context. When `false` it is omitted from the canonical settings, so existing fingerprints are unchanged. `maxGlossaryCandidates` 1–10 (3); `connectTimeoutSeconds` (10); `requestTimeoutSeconds` (30); `totalDeadlineSeconds` (60); `responseCapBytes` ≤ 8 MiB (1 MiB) |
| `openai` | `model` (required; no model is built in); `maxOutputTokens` ≥ 16 (required); `maxItemsPerRequest` ≤ 500 (50); `maxRequestBytes` (200,000); `requestOverheadTokens`; `reasoningEffort`; `temperature` 0–2 as a decimal string; `serviceTier`, only `default`; `connectTimeoutSeconds` (10); `requestTimeoutSeconds` (120); `totalDeadlineSeconds` (180); `responseCapBytes` ≤ 8 MiB (1 MiB) |
| `mock` | no fields |

**Credentials** are read only from the environment variables `DEEPL_AUTH_KEY` and `OPENAI_API_KEY`, and only by an adapter immediately before it sends. They are never written to output, logs, files or the workspace. `provider list` and `provider preview` read none, so their output cannot reveal whether a key is set.

**Fingerprint.** Each provider's effective settings have a SHA-256 fingerprint. It covers the provider name, contract version, rule versions, the prompt SHA-256, the resolved destination, and every setting of the provider's section and of `dispatch`. It covers no credential. A permit is bound to the fingerprint.

## Destinations and transport

Destinations are resolved by `OfficialDestinations`: only the official hosts above, over HTTPS on port 443. An untrusted destination is refused before any credential is read.

The shared `HttpTransport`:
- uses HTTP/1.1, never follows redirects, uses no proxy and no authenticator, and default TLS
- refuses to start when the JVM enables retries of non-idempotent requests (`jdk.httpclient.enableAllMethodRetry`) or disables hostname verification (`jdk.internal.httpclient.disableHostnameVerification`)
- checks the permit binding, destination and transport before reading the credential
- applies a connect timeout, a request timeout, a response cap that stops reading early, and a total deadline that cancels the still-pending exchange

Outcomes are typed by what happened, not by billing:

| Outcome | Meaning | Billing certainty | M5 Lite action |
|---|---|---|---|
| `NOT_SENT` | refused before transmission, or no connection carried a byte | `NOT_TRANSMITTED` | Release reserve, mark work item `FAILED` with the reason; no automatic retry |
| `REJECTED` | the provider refused (`4xx` other than `429`, or a redirect) | `UNKNOWN` | Mark `FAILED`; unknown cost held for owner reconciliation; no retry |
| `RATE_LIMITED` | temporary refusal, with any `Retry-After` | `UNKNOWN` | Mark `FAILED`; unknown cost held; no automatic retry |
| `QUOTA_EXHAUSTED` | quota, spend or glossary limit (DeepL `456`; OpenAI `429` with `insufficient_quota`, `credit_balance_exhausted`, `project_spend_limit_exceeded` or `organization_spend_limit_exceeded`) | `UNKNOWN` | Mark `FAILED`; unknown cost held; nobody retries until the owner acts |
| `INVALID_OUTPUT` | the response failed validation | `USAGE_REPORTED` if usage was reported, else `UNKNOWN` | Mark `FAILED`; settle reported usage or hold unknown cost; no automatic retry |
| `AMBIGUOUS` | the request may have reached the provider (timeout after sending, reset, `5xx`) | `UNKNOWN` | Hold reserve and mark attempt/work item `UNRESOLVED` with request/trace IDs; never resend; owner reconciles |

The transport never retries, and a permit stays consumed whatever happens. Diagnostics contain request IDs, statuses, reasons, provider error codes and trace IDs (`X-Trace-ID`, `x-request-id`). They never contain source text, context, glossary terms, hints, translations, model output or provider error bodies.

## Dispatch gate and permits

`DispatchGate.authorize` checks every condition and reports every failure:

1. **Provenance.** The stored plan exists (`UNKNOWN_PLAN`) with the expected digest (`PLAN_DIGEST_MISMATCH`). The request ID is one that a rebuild produces (`UNKNOWN_REQUEST`). A caller-prepared payload matches (`PAYLOAD_PROVENANCE_MISMATCH`). The request fits its limit (`REQUEST_TOO_LARGE`). A DeepL glossary is a current `VerifiedGlossary` for the request's entry set (`GLOSSARY_NOT_VERIFIED`).
2. **Plan mode.** The plan is not memory-only (`MEMORY_ONLY`).
3. **Rights and items, read now.** The snapshot's external-processing right is `PERMITTED` (`EXTERNAL_PROCESSING_NOT_PERMITTED`), and every item is an eligible provider item (`ITEM_NOT_ELIGIBLE`). Each transmitted hint still has active, permitted evidence (`HINT_EVIDENCE_NOT_ACTIVE`, `HINT_EVIDENCE_NOT_PERMITTED`). Each transmitted glossary entry is still approved (`GLOSSARY_ENTRY_NOT_APPROVED`).
4. **Opt-in** for the provider, plan, digest and operation (`NO_OPT_IN`).
5. **Credential** present (`NO_CREDENTIAL`).
6. **Price role** for billable sends. It must match the provider, the model or model type, and the unit (`PRICE_PROFILE_MISMATCH`).
7. **Reservation estimate** for billable sends (`COST_UNKNOWN`, `COST_OVERFLOW`).
8. **Reservation**, consumed atomically and last, so a refusal never consumes anything (`NO_RESERVATION`, `RESERVATION_SCOPE_MISMATCH`, `CURRENCY_MISMATCH`, `RESERVATION_EXHAUSTED`).

**Permits.** A permit binds the plan ID and digest, snapshot, operation, provider, destination, settings fingerprint, request ID, payload digest, and reservation ID and amount. It expires after `permitTtlSeconds`. `PermitRegistry` consumes a permit once, atomically (`NO_PERMIT`, `PERMIT_ALREADY_USED`). Before sending, the gate rejects expiry (`PERMIT_EXPIRED`) and re-evaluates conditions 2–5 (`AUTHORIZATION_STALE`). The resulting consumed permit authorizes one transmission attempt: the transport claims it atomically after the binding check and before reading the credential, so presenting it to an adapter again, directly or from several threads, gives `NOT_SENT` `PERMIT_ALREADY_USED` and no second HTTP exchange.

**Request identity.** Requests are built from the items that were eligible when the plan was stored, so request IDs depend only on the stored plan and the settings. Current rights, evidence and glossary approval are checked per request (condition 3), and a right withdrawn after planning is reported as `EXTERNAL_PROCESSING_NOT_PERMITTED`, never as `UNKNOWN_REQUEST`.

**Freshness.** Rights or remote glossary content can still change after that last check. The window ends at the first byte, and the permit time-to-live bounds it.

## Reservation estimate

The estimate is a **reservation estimate, not a billing bound**:
- **DeepL:** code points of the transmitted texts × the price per million.
- **OpenAI:** (body bytes + `requestOverheadTokens`) × the input price per million, plus `max_output_tokens` × the output price per million.

Arithmetic is checked and rounded up to 6 decimals. The OpenAI estimate assumes:
- at most one input token per body byte (byte-level BPE)
- the configured overhead covers message framing
- `max_output_tokens` caps visible and reasoning output together
- the standard tier at the uncached input price

These are documented assumptions, not provider guarantees: the real bill can differ. M5 Lite reconciles reported usage and holds missing usage for owner reconciliation.

The example estimate profile's translation role bills `["SOURCE"]` only, because DeepL does not bill `context` or glossary terms.

## Capability gaps

| Gap | Provider | Effect |
|---|---|---|
| `HINTS_NOT_SUPPORTED` | DeepL | Transmitted hints are not sent; the item records how many. |
| `GLOSSARY_NOT_APPLIED` | DeepL | Entries of an unrepresentable set, or all entries when `glossaries` is `false`, are not applied; each records its cause. |

## Commands

```bash
JAR=target/repertory-translator-*.jar
java -jar $JAR provider list
java -jar $JAR provider list --settings examples/provider-settings.example.json --json
java -jar $JAR provider preview --plan 1 --provider mock
java -jar $JAR provider preview --plan 1 --provider deepl --settings examples/provider-settings.example.json --json
java -jar $JAR provider preview --plan 1 --provider openai --settings examples/provider-settings.example.json --jsonl
```

`provider preview` opens the workspace read-only. It builds and prepares every request without sending, and reports:
- the recorded external-processing right and the settings fingerprint
- the eligible request count under conditions 2–3
- each request's items, texts and bytes (for a DeepL request that needs a glossary, including the reserved 96-byte `glossary_id` allowance), its refusals and capability gaps
- the glossary the request would need, as `UNRESOLVED` with no ID (no glossary call is made)
- the reservation estimate, or `PRICE_PROFILE_MISMATCH` naming the mismatching field

Payload text appears only with `--show-payload`. `deepl` and `openai` need `--settings`. Exit codes: 0 success; 2 for a missing plan, an unknown provider, missing settings or `--json` together with `--jsonl`; 3 for invalid settings.

## The real plan

For the real Synthesis plan, M3 estimated a **hypothetical** workload of at least 22,205 DeepL requests. That figure assumes external processing were permitted. The snapshot's recorded right is `UNKNOWN`, so **its actual M4 eligible request count is 0**, and every provider item is reported with `EXTERNAL_PROCESSING_NOT_PERMITTED`. The hypothetical figure is an estimate and never a dispatchable count. M5 Lite remains sequential; the M7 strategy choice addresses the volume.

## Optional live smoke test

`ProviderLiveSmokeIT` is the only test that may contact a real provider. It is not part of `./mvnw verify` and not required for M4. It runs only when all of the following are set:
- `-Drepertory.provider.live=deepl` or `openai`
- `-Drepertory.provider.live.authorized=true`
- the matching key variable
- `-Drepertory.provider.live.budget=<CUR>:<amount>`

Credentials alone never enable it. **The owner sets the authorization property for a specific run, after explicitly authorizing paid external requests. Agents never set it.**

Constraints on a run:
- The budget may not exceed 0.10 in its currency.
- It sends at most 2 translation requests per provider and creates no glossary.
- Its input is the synthetic 4-label smoke fixture (`src/test/resources/providers/smoke-tree-en.jsonl` and `smoke-tree-de.jsonl`), loaded from the classpath and checked against pinned SHA-256 values. It accepts no path, dataset or workspace.

It prints counts, usage, the model or model type and the verified date only. Results of an authorized run are recorded in the pull request.
