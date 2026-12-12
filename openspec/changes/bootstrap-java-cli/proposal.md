# Proposal

## Why

Milestone M0 ([issue #1](https://github.com/denrzv/repertory-translator/issues/1), `docs/roadmap.md`) needs a runnable, offline Java 25 skeleton with enforced build checks before any import or translation work starts. The planning baseline and ADR-001 are accepted, but the repository has no build, CLI entry point, architecture guardrails or CI. Every later milestone (M1–M9) depends on this foundation.

## What Changes

- Add a single-module Maven build for JDK 25 with a committed Maven Wrapper, pinned plugin and dependency versions, and build-time checks for the Java version, dependency convergence and banned frameworks (Spring, embedded servers in production scope).
- Add a `repertory` Picocli root command that supports `--help` and `--version`, rejects unknown arguments with diagnostics on stderr, and uses stable exit codes. It ships as an executable JAR. No subcommands, dataset access, credentials or network calls.
- Add SLF4J and Logback logging that writes diagnostics only to stderr, keeps stdout free for future machine-readable output, and masks credential-like values as defense in depth.
- Create the ports-and-adapters package layout from `docs/architecture.md` and enforce dependency direction with ArchUnit. Also enforce that production code outside outbound adapters cannot use network clients.
- Add an offline test foundation: JUnit 5, AssertJ, a localhost-only WireMock smoke test, and an integration test that runs the packaged JAR.
- Add a GitHub Actions workflow that runs `./mvnw verify` on Java 25 on Linux and macOS Apple Silicon without secrets.
- Document build, run and test commands, verified results and untested platforms in the README.

### Scope and non-goals

In scope: only the M0 acceptance criteria from issue #1 and `docs/roadmap.md`.

Out of scope, and deferred to later milestones:
- source adapters, dataset registration and import (M1)
- SQLite JDBC, Jackson and SQL migrations (M1+)
- translation memory, glossary and planning (M2–M3)
- provider adapters and any paid or live calls (M4)
- execution, budget and resume (M5)
- quality checks (M6), benchmarking (M7) and export (M8)

The skeleton never requires or reads datasets, API keys or configuration files. Spring, web servers, other databases, message brokers, GraalVM native-image and jpackage are excluded, as in ADR-001. Dataset discovery is complete and is not repeated.

## Capabilities

### New Capabilities

- `cli-contract`: The `repertory` command-line contract: help and version output, handling of unknown or missing arguments, stdout/stderr separation, stable exit codes and offline startup with no credentials.
- `diagnostic-logging`: Where diagnostics go, the default verbosity and protection against writing credentials to logs.
- `architecture-boundaries`: Enforced dependency direction between domain, application, adapter and bootstrap packages, plus confinement of network clients to outbound adapters.
- `build-verification`: Reproducible build through the committed wrapper, pinned toolchain requirements, offline-by-default tests, the packaged executable, and CI verification on supported platforms.

### Modified Capabilities

None. No main specs exist yet.

## Impact

- **New files**: `pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`, `.gitattributes`, sources under `src/main/java/com/github/denrzv/repertorytranslator/`, `src/main/resources/logback.xml`, tests under `src/test/java/...`, `.github/workflows/ci.yml`.
- **Updated docs**: `README.md` gets build/run/test commands, verification evidence and untested platforms. The roadmap is unchanged.
- **Dependencies** (versions checked on JDK 25.0.5 with a throwaway build, see `design.md`):
  - Compile and runtime: Picocli, SLF4J and Logback.
  - Test only: JUnit 5, AssertJ, WireMock (standalone) and ArchUnit.
  - Build tooling: Maven 3.9.16 through Maven Wrapper 3.3.4.
- **Systems**: GitHub Actions (Linux and macOS arm64 runners). No secrets, repository settings or external services.
- **Branch**: this session's assigned branch, `claude/beautiful-gauss-7himg3`, replaces the `feature/bootstrap-java-cli` branch suggested in `docs/development-workflow.md`.
