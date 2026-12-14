# Architecture — approved direction

## Component view
```plantuml
@startuml
actor "Dataset owner" as User
rectangle "Local Java CLI" {
  component "CLI / Picocli" as CLI
  component "Source adapters" as Import
  component "Translation orchestrator" as Orch
  component "Translation provider port" as Port
  component "Quality validator" as QA
  database "SQLite: state, glossary, memory" as DB
  file "Read-only source" as Source
  file "JSONL sidecars + report" as Export
}
cloud "DeepL API" as DeepL
cloud "OpenAI API" as OpenAI
User --> CLI
CLI --> Import
Source --> Import
component "Translation planner" as Plan
  component "Memory and glossary" as TM
  CLI --> Plan
  Plan --> TM
  Plan --> DB
  TM --> DB
  Orch --> TM
  Import --> DB
CLI --> Orch
Orch --> DB
Orch --> Port
Port --> DeepL
Port --> OpenAI
Orch --> QA
QA --> DB
CLI --> Export
DB --> Export
@enduml
```

## Packages (proposed)
`com.github.denrzv.repertorytranslator`: domain, application, adapter.in.cli, adapter.in.source, adapter.out.deepl, adapter.out.openai, adapter.out.sqlite, adapter.out.export, bootstrap. Domain depends on no adapter/framework. Use ports for source reader, provider, verifier, repositories and export. Start single Maven module; ArchUnit enforces direction.

### Provider dispatch (M4)

- **Packages.** `application.provider` holds the ports and the gate. The adapters are `adapter.out.mock`, `adapter.out.deepl`, `adapter.out.openai` and the shared `adapter.out.http` transport. `adapter.out.environment` supplies credentials and `adapter.out.filesystem` reads settings. ArchUnit restricts who may construct permits, verified glossaries and outcomes, and keeps network APIs out of the domain and the mock.
- **Two-phase provider port.** `TranslationProvider.prepare(request, glossary)` is deterministic and offline. It yields a `PreparedRequest` with its payload digest. `send(prepared, consumedPermit)` is the only network step. Preview and the gate use `prepare` only.
- **Gate and permits.** `DispatchGate` rebuilds the request from the stored plan, re-reads rights, evidence and glossary approval, checks opt-in, credential presence and price role, and consumes the budget reservation last. It issues a permit bound to the exact payload. `PermitRegistry` makes each permit single-use with compare-and-set. `DispatchService` rejects expired permits and revalidates before the adapter reads its credential.
- **Transport.** `HttpTransport` uses fixed official destinations, no redirects, proxy or authenticator, and refuses JVM settings that weaken TLS or retry non-idempotent requests. It applies timeouts, a response cap and a cancelling total deadline. It classifies outcomes as `NOT_SENT` or `AMBIGUOUS` with billing certainty, and never retries.
- **Details.** See [translation-providers.md](translation-providers.md).

## Domain model
- Dataset: ID, edition, source language, checksum, adapter version, provenance, rights status.
- Rubric: snapshot + row key, original native ID, optional ordinal, verbatim label and metadata. Validate explicit parents and cycles. Keep flat navigation derived.
- TranslationCandidate: immutable candidate ID, source row key and unit, target language, text, context hash, glossary/prompt version, provider/model, run ID, quality state, created time.
- ActiveTranslation: snapshot + row key + target language → candidate ID; history retained.
- GlossaryEntry: language pair, source/target term, context scope, version, status.
- TranslationMemory: exact-context key including source text, language pair, context, glossary/prompt/provider-policy versions → reusable candidate. Never reuse ambiguous words solely by spelling.
- Run/WorkItem: config hash, input checksum, budget, state, attempts, last error, checkpoint.
- UsageEvent: request ID, provider, estimated/reserved/actual units and costs, currency, outcome.
- QualityFinding: candidate, validator/rule version, severity, explanation.

Keep remedies and references non-translatable. Source changes create a distinct snapshot or explicit migration; never silently overwrite identity.

## Execution
Import → validate source structure → select items → resolve context/glossary → memory lookup → reserve budget → dispatch batch → validate mapping → persist candidate + usage/checkpoint transaction → semantic checks/repair → select active candidate → export.

DeepL positional responses map through verified request order; group only items sharing context. LLM returns strict JSON schema keyed by stable IDs; verify exact ID set; split/retry invalid batches rather than guess identity. Provider port returns usage, model metadata and typed errors. No tools or instructions from source data. Transient retries bounded. A crash after dispatch may incur cost; mark ambiguous requests and reconcile before retry (no exactly-once billing promise).

## CLI (proposed)
```sh
repertory inspect --input /path/to/data
repertory import --dataset synthesis --input /path/to/synthesis.sqlite --adapter synthesis
repertory memory build --dataset synthesis --source existing
repertory plan preview --dataset synthesis --chapter <sleep chapter id> --profile estimate-profile.json
repertory plan create --dataset synthesis --mode fill-missing --profile estimate-profile.json --budget EUR:100.00
repertory translate --dataset synthesis --chapter SLEEP --mode fill-missing --memory-only
repertory resume --run-id RUN_ID
repertory plan preview --dataset synthesis --term "stitching" --mode translate-all
repertory plan preview --dataset synthesis --subtree ROW_KEY --priority path-coverage --memory-only
repertory quality --dataset synthesis --review-limit 20
repertory export --dataset synthesis --format jsonl --output ./output
repertory export --dataset synthesis --format sqlite --output ./output
```
Selectors intersect; case-insensitive Unicode term match. Force creates candidate history. Nonzero exit for incomplete runs; export partial only explicitly, with manifest. Default paths under a configurable local workspace.

## Design references

[Domain model](domain-model.md) · [Storage](database-schema.md) · [Strategies](translation-strategies.md) · [Translation memory](translation-memory.md)

- [ADR-001: Java 25 local CLI with SQLite](adr/001-java-cli.md)
- [ADR-002 — Immutable sources and localization sidecars](adr/002-immutable-sources.md)
- [ADR-003 — Canonical rubric identity and source adapters](adr/003-canonical-rubrics.md)
- [ADR-004 — Context-aware translation memory](adr/004-translation-memory.md)
- [ADR-005 — Translation provenance and quality](adr/005-translation-provenance.md)
- [ADR-006 — Provider-independent pipeline](adr/006-translation-providers.md)
- [ADR-007 — Resumable execution and budget control](adr/007-resumable-execution.md)
