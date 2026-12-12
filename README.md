# Repertory Translator

Local-first CLI for Russian localization of English and German historical repertories. The project will preserve original records, reuse permitted translations and export separate JSONL and SQLite localizations.

**Planning baseline approved. Dataset discovery complete. No application code delivered yet.**

## Start with M0

1. Read [issue #1](https://github.com/denrzv/repertory-translator/issues/1) and the [Codex and Claude Code guide](docs/development-workflow.md). The project includes OpenSpec 2.4.0 skills for both agents.
2. Propose `bootstrap-java-cli` on a dedicated branch and review its artifacts before applying. M0 requires no source files, provider keys or translation jobs.
3. Follow the [roadmap](docs/roadmap.md) in milestone order. GitHub issue numbers reflect creation order.

## Product decisions

Start with missing Synthesis labels in chapters 2–42. Preserve supplied Russian text and audit it separately. Keep Old Symptoms as a deferred reference. Build portable, evidence-backed translation memory under the applicable permissions. Pilot Sleep, then prioritize high-impact parents. Extend to flat Publicum and Kent DE paths after the first export. Boericke prose is deferred.

## Design and evidence

- [Requirements](docs/PRD.md) · [Architecture and decisions](docs/architecture.md) · [Domain model](docs/domain-model.md) · [SQLite design](docs/database-schema.md)
- [Datasets](docs/datasets.md) · [Synthesis](docs/discovery/synthesis.md) · [OOREP](docs/discovery/oorep.md)
- [Memory](docs/translation-memory.md) · [Strategies](docs/translation-strategies.md) · [Quality](docs/translation-quality.md)
- [Example configuration](examples/config.yaml) · [Synthetic JSONL](examples/rubrics.jsonl)

Java 25 LTS, Maven Wrapper, Picocli, SQLite JDBC, Java HttpClient and Jackson. Single-module modular monolith. This is a translation utility. Historical content and machine translations have no clinical validation. Keep patient data, real databases, translation memories, outputs and credentials outside Git. External processing requires confirmed permissions, explicit opt-in and a budget.
