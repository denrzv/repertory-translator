# Architecture — proposed MVP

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

## Domain model
- Dataset: ID, edition, source language, checksum, adapter version, provenance, rights status.
- Rubric: composite dataset ID + rubric ID, parent ID scoped to dataset, ordinal, original text, source hash, metadata. Validate parent existence and cycles before translation.
- TranslationCandidate: immutable candidate ID, rubric ID, target language, text, context hash, glossary/prompt version, provider/model, run ID, quality state, created time.
- ActiveTranslation: rubric + target language → candidate ID; history retained.
- GlossaryEntry: language pair, source/target term, context scope, version, status.
- TranslationMemory: exact-context key including source text, language pair, context, glossary/prompt/provider-policy versions → reusable candidate. Never reuse ambiguous words solely by spelling.
- Run/WorkItem: config hash, input checksum, budget, state, attempts, last error, checkpoint.
- UsageEvent: request ID, provider, estimated/reserved/actual units and costs, currency, outcome.
- QualityFinding: candidate, validator/rule version, severity, explanation.

Keep remedies and references non-translatable. Source changes create a distinct snapshot or explicit migration; never silently overwrite identity.

## Execution
Import → validate graph → select items → resolve context/glossary → memory lookup → reserve budget → dispatch batch → validate mapping → persist candidate + usage/checkpoint transaction → semantic checks/repair → select active candidate → export.

DeepL positional responses map through verified request order; group only items sharing context. LLM returns strict JSON schema keyed by stable IDs; verify exact ID set; split/retry invalid batches rather than guess identity. Provider port returns usage, model metadata and typed errors. No tools or instructions from source data. Transient retries bounded. A crash after dispatch may incur cost; mark ambiguous requests and reconcile before retry (no exactly-once billing promise).

## CLI (proposed)
```sh
repertory inspect --input /path/to/data
repertory import --dataset boericke --input /path/to/data --adapter jsonl
repertory plan --dataset boericke --target ru --provider deepl
repertory translate --dataset boericke --target ru --max-cost 5
repertory resume --run-id RUN_ID
repertory translate --dataset boericke --term "stitching" --force
repertory translate --dataset boericke --subtree RUBRIC_ID --force
repertory quality --dataset boericke --review-limit 20
repertory export --dataset boericke --output ./output
```
Selectors intersect; case-insensitive Unicode term match. Force creates candidate history. Nonzero exit for incomplete runs; export partial only explicitly, with manifest. Default paths under a configurable local workspace.
