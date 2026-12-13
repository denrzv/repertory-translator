# Proposal: add-translation-providers

Milestone M4 — Implement mock, DeepL and OpenAI provider adapters ([issue #3](https://github.com/denrzv/repertory-translator/issues/3)). Depends on M3 (#9, archived as `2026-12-13-translation-planning`).

## Why

M3 produces reproducible plans whose `PROVIDER` items carry an exact effective input: the translation unit with its verbatim ancestor context, the transmitted glossary entries and the transmitted hints. Nothing can yet turn that input into a provider request, check the response, or report what the provider actually counted. M5 (resumable execution and budget accounting) needs a provider-independent port with typed outcomes and usage, and adapters whose request mapping, limits and failure modes have been proven offline. Without a dispatch gate that fails closed, the first adapter would also be the first code that could send licensed source text out of the machine.

## What Changes

- **Provider port.** A provider-independent `TranslationProvider` port takes one request of effective inputs and returns either validated translations mapped back to effective input IDs, or a typed failure. Both carry the usage the provider reported and the request's pinned settings fingerprint. Adapters never retry and never guess identity.
- **Request building.** A provider-independent request builder turns `PROVIDER` items of a stored plan into requests: distinct effective inputs, grouped as the provider's capabilities require (shared context and glossary for DeepL), split by the provider's hard limits and the configured limits, in plan order, each item with an opaque per-request key.
- **Mock adapter.** A deterministic, offline mock adapter with marked, reproducible outputs and computed usage. Fault injection for tests.
- **DeepL adapter.** `POST /v2/translate` with the shared ancestor context in `context`, `split_sentences=0`, `show_billed_characters`, a pinned `model_type`, and positional mapping in recorded order with strict cardinality checks. A gated DeepL glossary synchronization uploads a content-addressed v3 glossary for a request's transmitted entries and references it by `glossary_id`.
- **OpenAI adapter.** The Responses API with `store: false`, no tools, versioned instructions, the items as JSON data, and a strict JSON schema whose required properties are exactly the request's opaque keys. Refusals, incomplete responses, malformed JSON and wrong key sets are rejected without guessing.
- **Outcome classification.** HTTP statuses, provider error codes, timeouts and I/O failures are mapped to `REJECTED`, `RATE_LIMITED`, `QUOTA_EXHAUSTED`, `INVALID_OUTPUT`, `NOT_SENT` and `AMBIGUOUS` (billing unknown). Retry decisions and reconciliation stay with M5.
- **Dispatch gate.** Every external transmission (translation or glossary upload) requires a `DispatchPermit`. The gate issues one only when the plan is not memory-only, the snapshot's recorded external-processing right is `PERMITTED`, every item and glossary entry in the request is eligible, an explicit per-provider opt-in is present, the provider's credential is present, and, for billable requests, a budget reservation covers the request's conservative cost in the price currency. M4 defines the reservation contract; M5 provides the persistent ledger. Without one, live dispatch is unreachable.
- **Provider settings.** A strict local settings file (`repertory-provider-settings`, version 1) pins each provider's endpoint, model or model type, limits, timeouts and prompt and schema versions. Its canonical fingerprint, together with the adapter's contract version, is what M5 records in run metadata. Credentials come only from environment variables.
- **CLI.** A new offline `provider` group: `provider list` (adapters, contract versions, settings fingerprints, verified-contract dates) and `provider preview --plan <id> --provider <name>` (how a stored plan would be split into requests, with redacted payloads unless explicitly shown). No `provider` subcommand opens a network connection or reads a credential.
- **Payload redaction.** Source text, context, glossary terms, hints, model output and provider error bodies are never logged; diagnostics report counts, sizes, statuses, codes and provider trace IDs only.
- **Tests.** Offline contract tests against WireMock for every mapping, limit and failure mode, including timeouts, rate limits, malformed output and injection-like source text. One opt-in smoke integration test sends a few synthetic, non-repertory labels to the real APIs when the owner provides keys and an explicit property; it never runs in CI.
- **Example profile correction.** DeepL does not bill `context` characters or glossary terms. The example estimate profile's translation role bills `SOURCE` only.

## Capabilities

### New Capabilities
- `translation-providers`: the provider port, request building from effective inputs, opaque item keys, the mock adapter, outcome classification, usage reporting, provider settings and their fingerprint, and payload redaction.
- `deepl-provider`: the DeepL text translation contract (context, positional mapping, limits, billed characters, model type) and the DeepL glossary synchronization contract.
- `openai-provider`: the OpenAI Responses API contract (strict structured output keyed by opaque item keys, no tools, no storage, usage, refusal and incomplete handling).
- `dispatch-authorization`: the fail-closed gate that issues a `DispatchPermit` from rights, eligibility, opt-in, credential presence and a covering budget reservation.

### Modified Capabilities
- `cli-contract`: the root help lists `provider`; a new `provider` command group with its offline output contract.

## Impact

- **Code.** New `domain.provider` (requests, keys, outcomes, usage, settings, permit), `application.provider` (request builder, gate, preview service, ports), `adapter.out.mock`, `adapter.out.deepl`, `adapter.out.openai`, `adapter.out.filesystem` (settings reader) and `adapter.in.cli` (`provider` group). Java `HttpClient` and Jackson only; no new runtime dependency. The ArchUnit rules keep network clients inside `adapter.out.deepl` and `adapter.out.openai`.
- **Storage.** No migration. Plans are read; nothing provider-related is persisted until M5.
- **Data and rights.** The real Synthesis snapshot keeps `externalProcessing=UNKNOWN`, so the gate refuses it. Default tests never contact a provider. The smoke test uses synthetic labels only.
- **Docs.** `docs/translation-providers.md` (new), README, `docs/architecture.md`, `docs/roadmap.md`, and `examples/provider-settings.example.json` with placeholders and no credentials.

## Non-goals

- The execution engine, run and work-item state, candidate persistence, checkpoints, retries, persistent budget reservations and reconciliation (M5).
- Remote verification and repair prompts, quality checks and risk detection (M6).
- Benchmarks and the Sleep pilot (M7); exports (M8).
- Live translation of real repertory content, or any change to recorded rights.
- Translating anything but rubric and symptom labels: remedy names, abbreviations, codes, grades and rubric-remedy links never enter a request.
- Deleting or garbage-collecting DeepL glossaries; DeepL style rules and custom instructions; OpenAI batch, background or streaming modes; provider-side prompt caching controls.
- Workspace size optimization.
