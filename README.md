# Repertory Translator

Local-first CLI for Russian localization of English and German historical repertories. The project will preserve original records, reuse permitted translations and export separate JSONL and SQLite localizations.

**Planning baseline approved. Dataset discovery complete. M0 bootstrap in progress: an offline CLI skeleton with build checks. No import, translation or provider code yet.**

## Start with M0

1. Read [issue #1](https://github.com/denrzv/repertory-translator/issues/1) and the [Codex and Claude Code guide](docs/development-workflow.md). The project includes OpenSpec 2.4.0 skills for both agents.
2. Propose `bootstrap-java-cli` on a dedicated branch and review its artifacts before applying. M0 requires no source files, provider keys or translation jobs.
3. Follow the [roadmap](docs/roadmap.md) in milestone order. GitHub issue numbers reflect creation order.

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
| macOS arm64 (Apple Silicon), JDK 25 | Verified in CI (credential-free, not network-isolated); not verified locally |
| Windows | Not verified (`mvnw.cmd` is committed but untested) |

CI runs on pushes to `main` and on every pull request, including drafts. Run results are recorded in the pull request.

## CLI contract

stdout carries command results only (help, version, and later JSON/JSONL output). All diagnostics go to stderr.

| Exit code | Meaning |
|---|---|
| 0 | Success |
| 1 | Unexpected internal failure |
| 2 | Invalid usage: unknown option, unexpected argument or missing command |

### Diagnostics and credentials

- Every stderr line passes through one redacting channel. Bearer tokens, authorization headers, DeepL keys, `sk-` keys and `api_key=`/`token=`-style values are replaced by `[REDACTED]`.
- Rejected options are named without their value. `--name=value` is reported as `--name=[REDACTED]`, whatever the value is.
- Internal failures print one line naming only the exception type. Exception messages, causes and stack traces are never shown by default.
- Run with `java -Drepertory.log.level=DEBUG -jar …` to see details. Debug output is redacted too.
- Residual risk: a secret passed as a plain positional argument that does not look like a key (for example `repertory hunter2`) is echoed in the "Unmatched argument" message. Never pass credentials on the command line; later milestones read them from environment variables only.

## Logging

- SLF4J with Logback. The default configuration is [`src/main/resources/logback.xml`](src/main/resources/logback.xml).
- One console appender writes to stderr. There are no file or network appenders.
- The default level is `WARN`, so successful commands print nothing to stderr. Set the JVM system property `repertory.log.level` (for example `DEBUG`) to change it.
- Never log credentials or request and response payloads. Redaction of messages and stack traces is defense in depth, not permission.

## Product decisions

Start with missing Synthesis labels in chapters 2–42. Preserve supplied Russian text and audit it separately. Keep Old Symptoms as a deferred reference. Build portable, evidence-backed translation memory under the applicable permissions. Pilot Sleep, then prioritize high-impact parents. Extend to flat Publicum and Kent DE paths after the first export. Boericke prose is deferred.

## Design and evidence

- [Requirements](docs/PRD.md) · [Architecture and decisions](docs/architecture.md) · [Domain model](docs/domain-model.md) · [SQLite design](docs/database-schema.md)
- [Datasets](docs/datasets.md) · [Synthesis](docs/discovery/synthesis.md) · [OOREP](docs/discovery/oorep.md)
- [Memory](docs/translation-memory.md) · [Strategies](docs/translation-strategies.md) · [Quality](docs/translation-quality.md)
- [Example configuration](examples/config.yaml) · [Synthetic JSONL](examples/rubrics.jsonl)

Java 25 LTS, Maven Wrapper, Picocli, SQLite JDBC, Java HttpClient and Jackson. Single-module modular monolith. This is a translation utility. Historical content and machine translations have no clinical validation. Keep patient data, real databases, translation memories, outputs and credentials outside Git. External processing requires confirmed permissions, explicit opt-in and a budget.
