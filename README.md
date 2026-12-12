# Repertory Translator

A local-first batch translation tool for historical homeopathic repertory datasets. It creates Russian localizations of English and German rubric text while preserving source data, hierarchy, remedy identifiers, grades and references.

**Status:** planning / pre-MVP. No translation engine has been implemented yet.

## Goal

Translate multiple entire repertories with minimal manual effort. Produce reproducible, auditable machine translations suitable for import into a separate multilingual repertory application. Translate everything by default; optionally translate or retranslate selected rubrics, terms or subtrees.

## Proposed workflow

1. Register a local source dataset and its license/provenance.
2. Inspect its format and normalize it into canonical rubric records.
3. Estimate provider usage and cost without making paid requests.
4. Translate missing or stale localizations in resumable batches using parent rubric context and a versioned glossary.
5. Automatically validate structure and semantic risk; retry or escalate suspicious translations within a configured budget.
6. Optionally inspect a small prioritized sample or edit a term and retranslate affected records.
7. Export translations and a quality report. Preserve the original dataset unchanged.

## MVP

- English/German to Russian; multiple named datasets.
- Local CLI and SQLite working database.
- JSONL canonical input/output; source-specific adapters after inspection.
- DeepL and OpenAI translation providers behind a common interface; mock provider for tests.
- Persistent translation memory, glossary, cost controls, checkpoints and selective retranslation.
- Automatic validation; optional bounded review, no mandatory per-rubric approval.
- Source/translation provenance, quality flags and deterministic exports.

## Documentation

- [Product requirements](docs/PRD.md)
- [Architecture and data model](docs/architecture.md)
- [Translation and quality policy](docs/translation-quality.md)
- [Dataset onboarding](docs/datasets.md)
- [Implementation roadmap](docs/roadmap.md)
- [Example configuration](examples/config.yaml)
- [Canonical rubric example](examples/rubrics.jsonl)

## Scope and safety

This is a translation and data-processing utility, not a medical diagnosis or treatment recommendation engine. Machine-translated historical content is not clinically validated; accurate translation does not establish efficacy of homeopathy. Never send patient records to translation providers. Use only datasets for which processing and intended distribution are permitted. Source datasets, credentials and generated translations stay local by default.

## Development approach

The initial design is provisional until real source formats have been inspected. Python is proposed for a lightweight cross-platform CLI, SQLite and provider SDK ecosystem; the domain contract is language independent. No server, frontend or orchestration platform is required for the MVP.
