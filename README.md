# Repertory Translator

Local-first CLI for Russian localization of English and German historical repertories. The project will preserve original records, reuse permitted translations and export localizations as versioned JSONL. A SQLite sidecar is deferred until a concrete consumer requires it (ADR-002).

**Planning baseline approved. Dataset discovery complete. M0 bootstrap complete. M1 offline import complete. M2 translation memory and glossary complete: supplied Russian labels seed contextual, rights-scoped memory evidence with lookup, glossary candidates and approved terms, and versioned bundle export and import. M3 offline translation planning and cost estimation complete: reproducible, path-prioritized plans with memory routes and offline cost estimates from a strict local profile. M4 provider adapters complete: deterministic mock, DeepL and OpenAI adapters behind a dispatch gate with single-use permits, and read-only `provider list` and `provider preview` commands. M5 Lite sequential runs complete: `run start`, `resume`, `status`, `reconcile` and `export` with atomic checkpoints, a persistent budget ledger, local memory application and deterministic successful-result JSONL export. DeepL is the only real MVP provider; mock is offline and external glossaries, concurrency, automatic retries and rollback stay deferred. M6 Lite quality checks complete: a read-only `run quality` report and advisory `qualityFlags` in exported rows. M8 Lite localization export complete: versioned JSONL rows with typed native IDs and verified readback; the SQLite sidecar is deferred. M9 OOREP import complete: `--adapter oorep` reads Publicum from the OOREP SQLite projection.**

## Status and next steps

1. **M0 — Bootstrap Java 25 CLI and CI ([issue #1](https://github.com/denrzv/repertory-translator/issues/1)): complete.** The delivered behavior is specified in [`openspec/specs/`](openspec/specs) (`cli-contract`, `diagnostic-logging`, `architecture-boundaries`, `build-verification`). The change is archived at [`openspec/changes/archive/2026-12-12-bootstrap-java-cli`](openspec/changes/archive/2026-12-12-bootstrap-java-cli).
2. **M1 — Import Synthesis and synthetic JSONL offline ([issue #2](https://github.com/denrzv/repertory-translator/issues/2)): complete.** The delivered behavior is specified in [`openspec/specs/`](openspec/specs) (`dataset-registry`, `workspace-storage`, `source-graph-validation`, `synthesis-source-adapter`, `jsonl-source-adapter`, `coverage-reporting`, and the updated `cli-contract`). The change is archived at [`openspec/changes/archive/2026-12-12-import-synthesis`](openspec/changes/archive/2026-12-12-import-synthesis).
3. **M2 — Build contextual translation memory and glossary ([issue #8](https://github.com/denrzv/repertory-translator/issues/8)): complete.** The delivered behavior is specified in [`openspec/specs/`](openspec/specs) (`translation-memory`, `memory-matching`, `memory-interchange`, `glossary`, and the updated `cli-contract` and `workspace-storage`); the rules are in [docs/translation-memory.md](docs/translation-memory.md). The change is archived at [`openspec/changes/archive/2026-12-13-translation-memory`](openspec/changes/archive/2026-12-13-translation-memory).
4. **M3 — Plan translation and estimate costs offline ([issue #9](https://github.com/denrzv/repertory-translator/issues/9)): complete.** The delivered behavior is specified in [`openspec/specs/`](openspec/specs) (`translation-planning`, `path-priority`, `cost-estimation`, and the updated `cli-contract`, `glossary` and `workspace-storage`); the rules are in [docs/translation-planning.md](docs/translation-planning.md). The change is archived at [`openspec/changes/archive/2026-12-13-translation-planning`](openspec/changes/archive/2026-12-13-translation-planning).
5. **M4 — Implement mock, DeepL and OpenAI provider adapters ([issue #3](https://github.com/denrzv/repertory-translator/issues/3)): complete.** The delivered behavior is specified in [`openspec/specs/`](openspec/specs) (`translation-providers`, `dispatch-authorization`, `deepl-provider`, `openai-provider`, and the updated `cli-contract`); the contracts and rules are in [docs/translation-providers.md](docs/translation-providers.md). The change is archived at [`openspec/changes/archive/2026-12-14-add-translation-providers`](openspec/changes/archive/2026-12-14-add-translation-providers).
6. **M5 Lite — Safe sequential translation pipeline ([issue #4](https://github.com/denrzv/repertory-translator/issues/4)): complete.** The [M5 change](openspec/changes/archive/2026-12-15-execute-translation-runs) is archived. See the [canonical specifications](openspec/specs). Commands, states, accounting and limits are in [docs/execution.md](docs/execution.md).
7. **M6 Lite — Validate translated labels and flag quality concerns ([issue #5](https://github.com/denrzv/repertory-translator/issues/5)): complete.** The [M6 change](openspec/changes/archive/2026-12-15-check-localization-quality) is archived, and its behavior is in the canonical `localization-quality` and `cli-contract` [specifications](openspec/specs). The report and flags are described in [docs/execution.md](docs/execution.md#quality-review-m6-lite).
8. **M8 Lite — Usable localization output ([issue #7](https://github.com/denrzv/repertory-translator/issues/7)): complete.** The [M8 change](openspec/changes/archive/2026-12-15-export-localizations) is archived, and its behavior is in the canonical `cli-contract` [specification](openspec/specs). The consumer contract is in [docs/execution.md](docs/execution.md#localization-output-m8-lite); the SQLite sidecar is deferred by [ADR-002](docs/adr/002-immutable-sources.md).
9. **M9 — OOREP Publicum import ([issue #10](https://github.com/denrzv/repertory-translator/issues/10)): complete.** The [M9 change](openspec/changes/archive/2026-12-15-import-oorep) is archived; `--adapter oorep` imports one repertory of an OOREP SQLite projection as flat full paths (Publicum verified). The contract is in [docs/datasets.md](docs/datasets.md).
10. Follow the [roadmap](docs/roadmap.md) in milestone order. GitHub issue numbers reflect creation order.

## Build and run

Prerequisite: JDK 25. No separate Maven installation is needed, because the committed Maven Wrapper downloads Maven 3.9.16 and verifies its SHA-256 checksum.

```sh
./mvnw verify                                                # compile, test, package, integration-test, all build checks
java -jar target/repertory-translator-0.1.0-SNAPSHOT.jar --help
```

`./mvnw verify` fails early on a JDK older than 25, on unpinned plugins, on diverging dependency versions, on banned frameworks (Spring, embedded servers), on compiler warnings and on architecture violations.

### Verification guarantees

- **Credential-free, on every platform.** Default tests need no datasets, API keys or paid services. HTTP behavior is tested only against WireMock stubs on `127.0.0.1`, with system proxies bypassed. Packaged-JAR tests run with an environment reduced to `PATH`, `JAVA_HOME` and `HOME`.
- **Network-isolated, in Linux CI only.** The Linux CI job re-runs `./mvnw -o verify` inside a network namespace that has only loopback, after checking that an external host is unreachable.
- **Not network-isolated:** macOS CI runs, Windows, and local developer runs on any OS. There they are credential-free but could, in principle, reach the network.

### Platforms

| Platform | Status |
|---|---|
| Linux x64, JDK 25 | Verified locally and covered by CI (including network isolation) |
| macOS arm64 (Apple Silicon), JDK 25 | Verified locally before every pull request and in CI on pushes to `main` and manual runs (credential-free, not network-isolated) |
| Windows | Not verified (`mvnw.cmd` is committed but untested) |

CI runs Linux on every pull request, including drafts, and Linux plus macOS on pushes to `main` and on manual runs ("Run workflow"). The secret scan below runs on every push to any branch and on every pull request. Run results are recorded in the pull request.

## Import and coverage

Import a source file as an immutable snapshot of a named dataset, then report how much of it already has supplied Russian labels. The synthetic example file contains three datasets; this imports one of them:

```sh
JAR=target/repertory-translator-0.1.0-SNAPSHOT.jar
java -jar $JAR import --adapter jsonl --dataset synthetic-tree --input examples/rubrics.jsonl
java -jar $JAR coverage --dataset synthetic-tree
java -jar $JAR coverage --dataset synthetic-tree --json
```

- **Adapters.** `--adapter synthesis` reads a Synthesis SQLite file. `--adapter jsonl` reads strict UTF-8 JSONL, one record per line. `--adapter oorep` reads one repertory of an OOREP SQLite projection, selected by `--dataset` (for example `publicum`), as flat full paths. Their contracts are in [docs/datasets.md](docs/datasets.md).
- **Snapshots.** Each import is registered as `<dataset>:<adapter>:<adapter-version>:<sha256>`, with the full input digest. Re-importing the same file reports the existing snapshot as `ALREADY_REGISTERED`. A changed file becomes a new snapshot; registered snapshots are never modified. `coverage --snapshot <reference>` selects one by its full reference when a dataset has several.
- **Rights.** External processing, cross-dataset reuse and redistribution are recorded separately with `--rights <decision>=<value>` (`permitted`, `denied` or `unknown`). Each defaults to `unknown`, which is reported as not permitted, so the snapshot stays limited to local analysis. `--edition` and `--license-evidence` default to `unknown`.
- **Coverage.** Supplied labels, gaps, gap code points, complete full paths, unresolved paths, quarantined rows and remedy-linked rows, per scope. For Synthesis, the main chapters 2–42 come first, then every other chapter, then the total. The basis is always `SUPPLIED`: a filled label says nothing about its accuracy or review status.
- **Anomalies.** Duplicate native IDs, ambiguous, missing or out-of-scope parents, level and chapter mismatches, ambiguous or missing remedy references and out-of-range grades are recorded and quarantined, and every source row is kept. Malformed input, schema drift, invalid UTF-8, a parent cycle or a duplicate row key rejects the whole import with exit code 3.

### Workspace

- The workspace is `./workspace` unless `--workspace <dir>` is given. It holds `workspace.sqlite` and `workspace.lock`, and while an import runs, SQLite's rollback journal and a `tmp/` directory for managed temporary files. It contains source records and supplied labels: never commit it, and keep it outside the repository.
- Importing takes an exclusive operating-system lock on `workspace.lock`. A second import into the same workspace fails at once with exit code 3; coverage reads take no lock and see only published snapshots. A killed import leaves no visible snapshot, and the next import removes its partial rows and temporary files. Use a local file system: locks on network file systems are not reliable.
- The workspace schema is created and migrated by versioned SQL migrations. A workspace from a newer application version, or with altered migration history, is rejected with exit code 3 before anything is written, and left unchanged. The application never puts the workspace in WAL journal mode; coverage refuses a workspace in WAL mode or with a `workspace.sqlite-wal` file, and the next import restores a compatible one.

### Data safety

- Inputs are opened read only and never modified. SQLite never opens a Synthesis input in place: the adapter copies it to a private file in the workspace `tmp/` directory, opens only that copy read only and immutable, and deletes it afterwards. An input with a `-wal`, `-shm` or `-journal` file beside it, or one that changes during the import, is rejected.
- The input may not lie inside the workspace or alias a workspace file through links.
- Only the input's file name is stored, never its directory.
- Diagnostics name the line, table, column or row identity of a problem, never label or source text.
- Tests and CI use synthetic fixtures only. A licensed local Synthesis file can be checked with the opt-in test described in [docs/datasets.md](docs/datasets.md).

## Translation memory and glossary

Build evidence from the supplied labels of a published snapshot, then ask, row by row, whether it may be reused:

```sh
java -jar $JAR memory build --dataset synthetic-tree
java -jar $JAR memory lookup --dataset synthetic-tree --jsonl           # one result per gap row
java -jar $JAR memory evidence reject --evidence <id> --reason "wrong polarity" --preview
java -jar $JAR memory policy set --dataset synthetic-tree --cap missing=suggestion --reason "reviewed sample"
java -jar $JAR glossary candidates --dataset synthetic-tree --jsonl
```

- **Decisions.** Each row gets `REUSABLE`, `SUGGESTION`, `HINT`, `CONFLICT`, `NO_MATCH` or `QUARANTINED`, by the most specific context tier with usable evidence (exact path, chapter and parent, parent, text). A reuse decision describes evidence and context agreement only: it is not a human review or an accuracy judgment.
- **Provenance and caps.** Evidence keeps its snapshot, row, literal upstream tag and rights. By default, labels tagged `path` may be reused, `parent+text` only suggested, and other or missing tags only hinted; `memory policy set` changes a dataset's caps without a rebuild.
- **Rights.** Evidence may serve another dataset only when its snapshot was imported with `--rights cross-dataset-reuse=permitted`. Scopes can be narrowed, never broadened.
- **Revisions.** Every change publishes a memory revision. `memory lookup --revision <n>` reproduces an earlier answer exactly. Decisions and policy versions are appended, never edited.
- **Bundles.** `memory export --output <file>` writes a deterministic JSONL bundle outside the workspace and never replaces a file; `memory import --input <file>` validates it completely before writing and keeps or narrows scopes. If a bundle arrives before the snapshot it names, registering that snapshot later invalidates any entry that disagrees with it, so evidence never keeps broader rights than the local snapshot allows. A bundle is a local transfer file: its digest checks integrity only, and it must not be redistributed for entries whose redistribution right is not `PERMITTED`. Bundles contain source and label text, so never commit them.
- **Glossary.** Candidates are reported, never stored. Approved entries (`glossary approve`, `retire`, `list --version <n>`) are versioned owner decisions and never count as memory evidence.

Details: [docs/translation-memory.md](docs/translation-memory.md).

## Translation planning

Plan which rubric and symptom labels to translate, in which order and at what estimated cost, without contacting any provider:

```sh
java -jar $JAR plan preview --dataset synthetic-tree                                   # nothing is stored
java -jar $JAR plan preview --dataset synthetic-tree --memory-only --json
java -jar $JAR plan preview --dataset synthetic-tree --profile examples/estimate-profile.example.json --budget EUR:100.00
java -jar $JAR plan create --dataset synthetic-tree --profile examples/estimate-profile.example.json
java -jar $JAR plan show --plan 1 --jsonl                                              # one object per item
java -jar $JAR glossary approve --source-language en --target-language ru --source-term "stitching pain" \
    --target-term "колющая боль" --preview
```

- **Scope.** Only rubric and symptom labels are planned. Remedy names, abbreviations, identifiers, grades and rubric-remedy relationships are never items. Supplied labels are never changed; `--mode translate-all` schedules them without overwriting them.
- **Routes and order.** Each item is `MEMORY` (a `REUSABLE` lookup at the pinned revision), `PROVIDER`, or `UNMATCHED` (memory-only). Items are ranked in rounds by how many paths they would complete, and the report projects complete paths at `CURRENT`, `AFTER_MEMORY` and `AFTER_PLAN`.
- **Estimates.** Costs come only from a local profile with dated prices and explicit assumptions; missing inputs give `UNKNOWN`, never zero. Every amount is an estimate, not a bill or a billing bound. The example profile's prices are fictitious.
- **Rights.** Eligibility is recorded per item and operation. A snapshot without external-processing permission is never dispatchable; its estimate is labeled `TARGET_SNAPSHOT_AUTHORIZATION_ASSUMED` and grants no permission to send.
- **Reproducibility.** A plan pins the snapshot, its rights, the memory revision, the glossary version and the profile digest. `plan create` stores it once (`ALREADY_PLANNED` on repeats), and `plan show` prints exactly what the preview printed.

Details: [docs/translation-planning.md](docs/translation-planning.md). Plans and profiles with real prices are local working files; never commit them.

## Translation providers

Inspect the provider adapters and preview how a stored plan would be split into requests, without sending anything:

```sh
java -jar $JAR provider list --settings examples/provider-settings.example.json
java -jar $JAR provider preview --plan 1 --provider mock --jsonl
java -jar $JAR provider preview --plan 1 --provider deepl --settings examples/provider-settings.example.json --json
```

- **Nothing is sent.** `provider list` and `provider preview` read no credential, open no connection and write nothing. Run commands add dispatch in M5 Lite (see [docs/execution.md](docs/execution.md)).
- **Settings.** A strict local file (`repertory-provider-settings` v1) holds limits, timeouts and the OpenAI model; it never holds credentials or a base URL. Keys come only from `DEEPL_AUTH_KEY` and `OPENAI_API_KEY`, read only immediately before a send.
- **Gate.** Every request needs permitted rights and eligible items read at that moment, an explicit opt-in, a credential, a matching price role and an atomically consumed budget reservation. Each send uses a single-use permit bound to the exact payload.
- **Preview.** Reports the recorded right, eligible requests, sizes, capability gaps (DeepL receives no hints), glossaries needed as `UNRESOLVED`, and reservation estimates, which are not billing bounds. Payload text appears only with `--show-payload`.

Details: [docs/translation-providers.md](docs/translation-providers.md). Settings files are local; never commit a file with real keys (none belong in it anyway).

## Translation runs

M5 Lite runs a stored plan sequentially through `run start`, `resume`, `status`, `reconcile` and `export`, with durable checkpoints, a persistent budget ledger, local memory apply and deterministic successful-result JSONL export. DeepL is the only real MVP provider; mock is offline, OpenAI is dormant, external glossaries are disabled and nothing retries automatically. M6 Lite adds the read-only `run quality` report and advisory `qualityFlags` in export rows; structurally broken results exit 3 ([quality review](docs/execution.md#quality-review-m6-lite)). See [docs/execution.md](docs/execution.md#offline-packaged-jar-example) for the verified offline example, states, crash boundaries, holds, reconciliation, paid preflight and rights.

## CLI contract

stdout carries command results only: help, version, summaries and reports. With `--json`, stdout holds exactly one JSON document; with `--jsonl` (memory lookup, glossary candidates, plan show and provider preview), one JSON object per line. Passing both exits with code 2. All diagnostics go to stderr, and nothing else is printed during an import.

| Exit code | Meaning |
|---|---|
| 0 | Success |
| 1 | Unexpected internal failure |
| 2 | Invalid usage: unknown or missing option, invalid dataset ID or rights, missing input file, unknown or ambiguous snapshot, changed metadata on re-import, unknown row key, evidence, glossary entry or memory revision, unknown run or attempt, invalid run opt-in/budget/amount/reason, an existing export output or one inside the workspace, a duplicate active glossary entry |
| 3 | Rejected input or workspace: invalid source data or schema drift, a source or bundle that changed during import, an invalid or inconsistent bundle, a non-dispatchable or unpermitted run plan, a mismatched run binding on resume, a corrupt ledger, an export destination that appeared meanwhile, a missing, locked, unsafe or incompatible workspace |

### Diagnostics and credentials

- Every stderr line passes through one redacting channel. Bearer tokens, authorization headers, DeepL keys, `sk-` keys and `api_key=`/`token=`/`password=`-style values are replaced by `[REDACTED]`. Quoted values, in double or single quotes (`Authorization: "Basic …"`, `password='…'`, JSON), are masked up to the closing quote.
- Rejected options are named without their value. `--name=value` is reported as `--name=[REDACTED]`, whatever the value is.
- Rejected input or workspace (exit codes 2 and 3) prints one line with a reason that never contains label text.
- Internal failures print one line naming only the exception type. Exception messages, causes and stack traces are never shown by default.
- Run with `java -Drepertory.log.level=DEBUG -jar …` to see details. Debug output is redacted too.
- Residual risk: a secret passed as a plain positional argument that does not look like a key (for example `repertory hunter2`) is echoed in the "Unmatched argument" message. Never pass credentials on the command line; credentials are read from environment variables only.

## Logging

- SLF4J with Logback. The default configuration is [`src/main/resources/logback.xml`](src/main/resources/logback.xml).
- One console appender writes to stderr. There are no file or network appenders.
- The default level is `WARN`. `run start` writes its early run ID to stderr, while other successful commands keep stderr empty. Set the JVM system property `repertory.log.level` (for example `DEBUG`) to change it.
- Never log credentials or request and response payloads. Redaction of messages and stack traces is defense in depth, not permission.

## Secret scanning

[Gitleaks](https://github.com/gitleaks/gitleaks) 8.30.1 scans for committed credentials. It is defense in depth: credentials belong in environment variables and never in Git.

- **CI.** [`.github/workflows/secret-scan.yml`](.github/workflows/secret-scan.yml) runs on every push and every pull request. It fetches the full history, installs Gitleaks 8.30.1 after checking its SHA-256, runs the self-test and then scans all history reachable from the commit. Any finding fails the job. Actions are pinned to commit SHAs, and the job uses no secrets.
- **Rules.** [`.gitleaks.toml`](.gitleaks.toml) extends the default Gitleaks rules without disabling any. Nothing is excluded by directory, so `src/test`, `openspec`, `docs` and `examples` are scanned.
- **Redaction.** Always run with `--redact`. Findings name the rule, file, line and commit, and show the value as `REDACTED`.

### Install and run locally

Install Gitleaks 8.30.1 from the [release page](https://github.com/gitleaks/gitleaks/releases/tag/v8.30.1) and check the archive against the release's `gitleaks_8.30.1_checksums.txt`, or use a package manager that provides that version (`gitleaks version` prints it). Then, from the repository root:

```sh
gitleaks git --redact --verbose .        # full history, as in CI (.gitleaks.toml is picked up automatically)
gitleaks dir --redact --verbose .        # working tree, including uncommitted files
scripts/verify-secret-scanning.sh        # self-test: synthetic secrets in temporary repositories (Linux/macOS)
```

The pre-commit hook runs the same version on staged changes. It is built from the pinned Gitleaks commit, so it needs [pre-commit](https://pre-commit.com/) but no Gitleaks installation (pre-commit builds the hook with Go, using an installed toolchain or downloading one):

```sh
pipx install pre-commit                   # or: pip install pre-commit
pre-commit install                        # once per clone
pre-commit run gitleaks --all-files       # optional manual run
```

A blocked commit prints the finding with the value redacted. Remove the value, and rotate the credential if it was real. If a real credential has already been pushed, rotate it first; rewriting history is an owner decision.

### Synthetic test credentials

Prefer test values that do not match a real credential format, such as `sk-proj-ABCDEFGHIJKLMNOPQRSTUV`; the current tests need no exceptions. If a test needs a realistic, format-valid value, use the narrowest exception:

1. An inline `gitleaks:allow` comment on that one line, with a comment saying the value is synthetic.
2. Otherwise, an `[[allowlists]]` entry in `.gitleaks.toml` with a `description`, `condition = "AND"`, one exact file path and the exact value. A commented template is in the file.

Directory-wide, path-only and rule-disabling exceptions are not allowed. Each exception is reviewed in its pull request. The self-test fails if `src/test` or `openspec` is excluded.

## Product decisions

Start with missing Synthesis labels in chapters 2–42. Preserve supplied Russian text and audit it separately. Keep Old Symptoms as a deferred reference. Build portable, evidence-backed translation memory under the applicable permissions. Pilot Sleep, then prioritize high-impact parents. Extend to flat Publicum and Kent DE paths after the first export. Boericke prose is deferred.

## Design and evidence

- [Requirements](docs/PRD.md) · [Architecture and decisions](docs/architecture.md) · [Domain model](docs/domain-model.md) · [SQLite design](docs/database-schema.md)
- [Datasets](docs/datasets.md) · [Synthesis](docs/discovery/synthesis.md) · [OOREP](docs/discovery/oorep.md)
- [Memory](docs/translation-memory.md) · [Execution](docs/execution.md) · [Strategies](docs/translation-strategies.md) · [Quality](docs/translation-quality.md)
- [Example configuration](examples/config.yaml) · [Synthetic JSONL](examples/rubrics.jsonl)

Java 25 LTS, Maven Wrapper, Picocli, SQLite JDBC, Java HttpClient and Jackson. Single-module modular monolith. This is a translation utility. Historical content and machine translations have no clinical validation. Keep patient data, real databases, translation memories, outputs and credentials outside Git. External processing requires confirmed permissions, explicit opt-in and a budget.
