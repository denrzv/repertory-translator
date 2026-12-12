# Implementation roadmap

| Milestone | Deliverable | Exit criteria |
|---|---|---|
| M0 | Java CLI skeleton, CI, offline tests | Maven verify passes on Java 25; help works; no secrets |
| M1 | Dataset import and catalog | Synthetic JSONL + first real adapter; graph validation and inventory; unchanged source |
| M2 | Translation provider port + DeepL/OpenAI + planning | Mock and contract tests; dry-run usage; context-aware batching and exact response mapping |
| M3 | Durable execution | SQLite state/migrations, memory, glossary, retry, resume, budget, targeted selection |
| M4 | Quality pipeline | Automated checks, risk-based verifier, capped repair, optional review and report |
| M5 | Benchmark and Boericke pilot | Measured counts, provider comparison, small review sample if available, complete pilot within budget |
| M6 | Export and multi-dataset rollout | Deterministic sidecars, manifest, repeatable import of additional EN/DE sources |

Dependencies: M0 → M1 → M2 → M3 → M4 → M5 → M6. Export contract can be tested earlier. Real source format and license discovery gates external translation; no need to delay offline implementation.

## Definition of done
Code/tests/documentation committed; acceptance criteria verified; no secrets or unlicensed source files; failures and cost uncertainty documented. Real API tests opt-in. User-facing instructions and code in English.
