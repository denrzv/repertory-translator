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

### Sequential execution (M5 Lite)

`ResumeService` owns start, resume and reconcile under the workspace lock; `RunOrchestrator` builds the immutable context once, verifies stored bindings per session, derives fixed work items and authorizes only the requested plan data. Each external operation uses a pre-dispatch transaction (reserve, `IN_FLIGHT` attempt, item) and a post-response transaction (outcome, usage, ledger, candidate, selection, item, run state) outside HTTP; local `MEMORY` apply uses a local transaction after revalidating evidence. Ambiguous outcomes stay `UNRESOLVED` with the reserve held for owner reconciliation; status and export are read-only. DeepL is the sole real MVP provider, mock stays offline, OpenAI stays dormant, external glossaries are disabled and nothing retries automatically. Details: [execution.md](execution.md) and [ADR-007](adr/007-resumable-execution.md).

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
Import → validate → select items → memory lookup → reserve → sequential dispatch with pre-dispatch and post-response checkpoints → candidates and active selection → successful-only JSONL export. Local `MEMORY` apply needs no network, reservation or credential; M5 Lite stops at this pipeline. Provider responses map through verified request order; source text is untrusted data and never instructions. No outcome is retried automatically. A crash after dispatch may incur cost; ambiguous attempts stay `UNRESOLVED` with their charge held for owner reconciliation without resending (no exactly-once billing promise). See [execution.md](execution.md).

## CLI

Current commands are documented in [README](../README.md); run commands, states and accounting are in [execution.md](execution.md).

## Design references

[Domain model](domain-model.md) · [Storage](database-schema.md) · [Execution](execution.md) · [Strategies](translation-strategies.md) · [Translation memory](translation-memory.md)

- [ADR-001: Java 25 local CLI with SQLite](adr/001-java-cli.md)
- [ADR-002 — Immutable sources and localization sidecars](adr/002-immutable-sources.md)
- [ADR-003 — Canonical rubric identity and source adapters](adr/003-canonical-rubrics.md)
- [ADR-004 — Context-aware translation memory](adr/004-translation-memory.md)
- [ADR-005 — Translation provenance and quality](adr/005-translation-provenance.md)
- [ADR-006 — Provider-independent pipeline](adr/006-translation-providers.md)
- [ADR-007 — Resumable execution and budget control](adr/007-resumable-execution.md)
