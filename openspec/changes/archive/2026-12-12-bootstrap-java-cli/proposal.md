# Proposal

## Why

Milestone M0 ([issue #1](https://github.com/denrzv/repertory-translator/issues/1), `docs/roadmap.md`) needs a runnable, offline Java 25 skeleton with enforced build checks before any import or translation work starts. The planning baseline and ADR-001 are accepted, but the repository has no build, CLI entry point, architecture guardrails or CI. Every later milestone (M1–M9) depends on this foundation.

## What Changes

- Add a single-module Maven build for JDK 25 with a committed Maven Wrapper, pinned plugin and dependency versions, and build-time checks for the Java version, dependency convergence and banned frameworks (Spring, embedded servers in production scope).
- Add a `repertory` Picocli root command that supports `--help`/`-h` and `--version`/`-V`, rejects unknown arguments with diagnostics on stderr, and uses stable exit codes. It ships as an executable JAR. No subcommands, dataset access, credentials or network calls.
- Add SLF4J and Logback logging that writes diagnostics only to stderr, keeps stdout free for future machine-readable output, and masks credential-like values as defense in depth.
- Route every CLI diagnostic, including parser errors that echo arguments and internal-failure messages, through one protected stderr channel that applies the same masking. The channel never echoes option values or raw exception messages.
- Create the ports-and-adapters package layout from `docs/architecture.md`. ArchUnit analyzes the entire production output and enforces package placement, dependency direction, network-client confinement and the protected diagnostic channel, and each rule is proven non-vacuous with a fixture.
- Add an offline test foundation: JUnit 5, AssertJ, a localhost-only WireMock smoke test, and an integration test that runs the packaged JAR. Tests are credential-free on all platforms.
- Add a GitHub Actions workflow that runs `./mvnw verify` on Java 25 on Linux and macOS Apple Silicon for pushes to `main` and for all pull requests, including drafts, without secrets. On Linux it also re-runs the verification offline inside a network namespace that has only loopback. Network isolation on other platforms is a documented limitation.
- Add Gitleaks secret scanning as defense in depth: a dedicated GitHub Actions workflow on every push and pull request that scans the full Git history with the default rules, redacted output and a pinned, checksum-verified Gitleaks; a self-test with synthetic secrets in temporary repositories; a pinned pre-commit hook; and a policy of narrowly scoped, documented exceptions for synthetic test credentials.
- Align the delivery workflow: implementation evidence comes from CI on a draft pull request that references #1, before the independent review and archival. `docs/development-workflow.md` is updated accordingly.
- Document build, run and test commands, verification guarantees and uncovered platforms in the README. Environment-specific troubleshooting goes in `docs/development-workflow.md`.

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
- `diagnostic-logging`: Where logs and other diagnostics go, the default and debug verbosity, and protection of all stderr output against credentials and raw exception details.
- `architecture-boundaries`: Complete analysis of the production output, enforced package placement and dependency direction between domain, application, adapter and bootstrap packages, and confinement of network clients to outbound adapters.
- `build-verification`: Reproducible build through the committed wrapper, pinned toolchain requirements, credential-free tests, network-isolated verification on Linux CI, the packaged executable, CI verification on supported platforms, and secret scanning in CI and before commits.

### Modified Capabilities

None. No main specs exist yet.

## Impact

- **New files**: `pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`, `.gitattributes`, sources under `src/main/java/com/github/denrzv/repertorytranslator/`, `src/main/resources/logback.xml`, tests under `src/test/java/...`, `.github/workflows/ci.yml`, `.github/workflows/secret-scan.yml`, `.gitleaks.toml`, `.pre-commit-config.yaml`, `scripts/verify-secret-scanning.sh`.
- **Updated docs**: `README.md` gets build/run/test commands, the exit-code and diagnostics policy, verification guarantees and uncovered platforms. `docs/development-workflow.md` gets the draft-pull-request review sequence (updated during planning), the pre-commit setup and an environment troubleshooting section. `README.md` also documents secret scanning, and `AGENTS.md` gets the secret-scanning rules for agents. The roadmap is unchanged.
- **Dependencies** (versions checked on JDK 25.0.5 with a throwaway build, see `design.md`):
  - Compile and runtime: Picocli, SLF4J and Logback.
  - Test only: JUnit 5, AssertJ, WireMock (standalone) and ArchUnit.
  - Build tooling: Maven 3.9.16 through Maven Wrapper 3.3.4.
- **Build tooling** (secret scanning): Gitleaks 8.30.1, as a checksum-verified binary in CI and through the pre-commit framework locally.
- **Systems**: GitHub Actions (Linux and macOS arm64 runners; a Linux runner for secret scanning) and a draft pull request for CI evidence. No secrets, repository settings or external services.
- **Branch**: this session's assigned branch, `claude/beautiful-gauss-7himg3`, replaces the `feature/bootstrap-java-cli` branch suggested in `docs/development-workflow.md`.
