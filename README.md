# Repertory Translator

Local-first CLI for Russian localization of English and German historical repertories. The project will preserve original records, reuse permitted translations and export separate JSONL and SQLite localizations.

**Planning baseline approved. Dataset discovery complete. M0 bootstrap complete: an offline Java 25 CLI skeleton with build checks, architecture rules, protected diagnostics, CI on Linux and macOS, and secret scanning. No import, translation or provider code yet. Next: M1.**

## Status and next steps

1. **M0 — Bootstrap Java 25 CLI and CI ([issue #1](https://github.com/denrzv/repertory-translator/issues/1)): complete.** The delivered behavior is specified in [`openspec/specs/`](openspec/specs) (`cli-contract`, `diagnostic-logging`, `architecture-boundaries`, `build-verification`). The change is archived at [`openspec/changes/archive/2026-12-12-bootstrap-java-cli`](openspec/changes/archive/2026-12-12-bootstrap-java-cli).
2. **Next: M1 — Import Synthesis and synthetic JSONL offline ([issue #2](https://github.com/denrzv/repertory-translator/issues/2)).** Read the [Codex and Claude Code guide](docs/development-workflow.md), then propose `import-synthesis` on a dedicated branch and review its artifacts before applying. The project includes OpenSpec 2.4.0 skills for both agents.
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

CI runs on pushes to `main` and on every pull request, including drafts. The secret scan below runs on every push to any branch and on every pull request. Run results are recorded in the pull request.

## CLI contract

stdout carries command results only (help, version, and later JSON/JSONL output). All diagnostics go to stderr.

| Exit code | Meaning |
|---|---|
| 0 | Success |
| 1 | Unexpected internal failure |
| 2 | Invalid usage: unknown option, unexpected argument or missing command |

### Diagnostics and credentials

- Every stderr line passes through one redacting channel. Bearer tokens, authorization headers, DeepL keys, `sk-` keys and `api_key=`/`token=`/`password=`-style values are replaced by `[REDACTED]`. Quoted values, in double or single quotes (`Authorization: "Basic …"`, `password='…'`, JSON), are masked up to the closing quote.
- Rejected options are named without their value. `--name=value` is reported as `--name=[REDACTED]`, whatever the value is.
- Internal failures print one line naming only the exception type. Exception messages, causes and stack traces are never shown by default.
- Run with `java -Drepertory.log.level=DEBUG -jar …` to see details. Debug output is redacted too.
- Residual risk: a secret passed as a plain positional argument that does not look like a key (for example `repertory hunter2`) is echoed in the "Unmatched argument" message. Never pass credentials on the command line; later milestones read them from environment variables only.

## Logging

- SLF4J with Logback. The default configuration is [`src/main/resources/logback.xml`](src/main/resources/logback.xml).
- One console appender writes to stderr. There are no file or network appenders.
- The default level is `WARN`, so successful commands print nothing to stderr. Set the JVM system property `repertory.log.level` (for example `DEBUG`) to change it.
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
- [Memory](docs/translation-memory.md) · [Strategies](docs/translation-strategies.md) · [Quality](docs/translation-quality.md)
- [Example configuration](examples/config.yaml) · [Synthetic JSONL](examples/rubrics.jsonl)

Java 25 LTS, Maven Wrapper, Picocli, SQLite JDBC, Java HttpClient and Jackson. Single-module modular monolith. This is a translation utility. Historical content and machine translations have no clinical validation. Keep patient data, real databases, translation memories, outputs and credentials outside Git. External processing requires confirmed permissions, explicit opt-in and a budget.
