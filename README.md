# Repertory Translator

Local-first batch translation of historical homeopathic repertory datasets from English and German into Russian. Preserve source rubric IDs, hierarchy, remedy codes, grades and references.

**Status:** planning / pre-MVP. No translation engine implemented.

## Goal
Automatically translate entire datasets with little or no manual review; optionally select individual terms, rubric IDs or subtrees for translation and correction. Produce auditable localization sidecars for a separate multilingual repertory application.

## Workflow
Register and inspect source → normalize → dry-run cost estimate → resumable batch translation → automated quality checks and bounded repair → optional targeted review → export.

## Stack
Java 25 LTS, Maven Wrapper, Picocli, Java HttpClient, Jackson (JSON/YAML), SQLite JDBC, versioned SQL migrations, SLF4J/Logback, virtual threads with bounded concurrency, JUnit 5, AssertJ, WireMock, ArchUnit, GitHub Actions. No Spring Boot or HTTP server in the MVP. Exact dependency versions will be pinned and compatibility tested during bootstrap.

## Development workflow
Use standard OpenSpec (built-in spec-driven schema, core profile) with Codex and Claude Code. GitHub Issues remain the backlog. See [setup and workflow](docs/development-workflow.md) and [project configuration](openspec/config.yaml). Official skills must be initialized using the OpenSpec CLI; do not recreate them manually.

## Design documents
- [Product requirements](docs/PRD.md)
- [Architecture and data model](docs/architecture.md)
- [ADR-001: Java CLI and storage](docs/adr/001-java-cli.md)
- [Translation and quality policy](docs/translation-quality.md)
- [Dataset onboarding](docs/datasets.md)
- [Implementation roadmap](docs/roadmap.md)
- [Example configuration](examples/config.yaml)
- [Canonical rubric example](examples/rubrics.jsonl)

## Scope and safeguards
Translation utility only, not a medical diagnosis or treatment engine. Historical homeopathic content and machine translations are not clinically validated. Accurate translation does not establish efficacy. Never upload patient records. Verify dataset rights for processing and redistribution. Credentials, real datasets and outputs remain local by default. Preserve all original data unchanged.

## Current assumptions
Boericke is the intended first candidate; actual user-owned source formats, editions, sizes and licenses are not yet inspected. Start with synthetic JSONL fixtures and add source-specific adapters after inspection. Translation providers, pricing and quality thresholds are configurable and must be tested before full runs.
