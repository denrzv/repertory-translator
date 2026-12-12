# Design

## Context

The repository holds the approved planning baseline, accepted ADRs (ADR-001: Java 25 CLI, Maven Wrapper, Picocli, SLF4J/Logback, JUnit 5, AssertJ, WireMock, ArchUnit, GitHub Actions) and an empty OpenSpec spec set. There is no `pom.xml`, source tree or CI. The proposal covers motivation and scope. The specs `cli-contract`, `diagnostic-logging`, `architecture-boundaries` and `build-verification` define the required behavior.

Constraints that shape the approach:
- Single Maven module with ports and adapters, plain constructor wiring, and no Spring or servers (ADR-001, AGENTS.md).
- macOS Apple Silicon is the primary development platform. Linux is used for CI and cloud agents.
- Default tests are offline. Agent and cloud environments set a JVM-wide HTTPS proxy through `JAVA_TOOL_OPTIONS`, so tests must bypass system proxies explicitly when talking to loopback stubs.
- Later milestones add Jackson, SQLite JDBC, migrations and providers. M0 must not pre-build them, but it must not block them either.

## Goals / Non-Goals

**Goals:**
- A minimal build whose checks (Java version, convergence, banned dependencies, lint warnings as errors, architecture rules) fail fast and explain themselves.
- Version choices backed by an actual JDK 25 build, not by release notes alone.
- A package skeleton later milestones fill in without restructuring.

**Non-Goals:**
- Subcommands, configuration loading, a workspace directory or a `--verbose` flag. These are added with the first command that needs them, beginning in M1.
- Separate Maven modules or JPMS `module-info`. Package rules are enforced by ArchUnit. JPMS can be revisited with a later ADR.
- Distribution packaging beyond an executable JAR (native-image and jpackage are deferred by ADR-001), artifact publishing and release automation.
- Windows support. `mvnw.cmd` is committed but not verified.

## Decisions

### D1. Versions (checked 2026-12-12 against Maven Central and on JDK 25.0.5)

A throwaway spike project outside the repository was built with `mvn verify` on OpenJDK 25.0.5 (Linux x64), with `-Xlint:all -Werror`. It included:
- Picocli help and an unknown option, run both in-process and through the shaded JAR
- ArchUnit importing Java 25 class files
- WireMock serving a request to `java.net.http.HttpClient` on 127.0.0.1
- the enforcer rules

The build passed on Maven 3.9.16 and on Maven 3.10.3, with every plugin below pinned and the build checks of D8 active. The spike also confirmed two failure paths:
- A wrong `distributionSha256Sum` makes the wrapper abort before Maven runs.
- JDK 21 fails `requireJavaVersion` with "Detected JDK … is version 21 … not in the allowed range [25,)". The cloud environment's `/etc/mavenrc` pins Maven to JDK 25, so this check needs `MAVEN_SKIP_RC=true` there.

| Component | Version | Notes |
|---|---|---|
| Maven (via wrapper) | 3.9.16 | Mature line. 3.10.3 also passed but was released 2026-12-07, so it waits for a later, deliberate upgrade. Maven 4 is still a release candidate. |
| Maven Wrapper | 3.3.4, `only-script` | No committed `maven-wrapper.jar`. Distribution SHA-256 pinned (`5af3b743dd8b876b5c45da33b676251e5f1687712644abb4ee519ca56e1d89ce`, derived from an archive matching Apache's published SHA-512). |
| Picocli | 4.7.7 | No annotation processor needed (no native-image). |
| SLF4J API | 2.0.19 | Aligned with what `logback-classic` 1.6.8 declares. In the spike, 2.0.20 failed `dependencyConvergence`. |
| Logback Classic | 1.6.8 | Runtime scope. |
| JUnit | BOM 5.14.5 (Jupiter) | ADR-001 names JUnit 5. JUnit 6.1.x exists, but upgrading is a separate decision. |
| AssertJ | 3.27.7 | |
| WireMock | `wiremock-standalone` 3.13.2 | Shaded artifact. Its Jetty and Jackson are relocated, so they cannot clash with the Jackson the project adds in M1. WireMock 4 is still in beta. |
| ArchUnit | `archunit-junit5` 1.5.1 | Reads Java 25 class files. |
| compiler / surefire / failsafe / shade / enforcer plugins | 3.15.0 / 3.5.6 / 3.5.6 / 3.6.2 / 3.7.0 | Surefire and Failsafe stay on the 3.5.x line, as verified. Newer plugin lines (compiler 3.16, surefire 3.6) are deferred upgrades. |
| clean / resources / jar / install / deploy / site plugins | 3.5.0 / 3.4.0 / 3.5.0 / 3.2.0 / 3.2.0 / 3.22.0 | Pinned because `requirePluginVersions` rejects lifecycle plugins without explicit versions. |
| GitHub Actions | `actions/checkout` v7.0.1 (`3d3c42e5aac5ba805825da76410c181273ba90b1`), `actions/setup-java` v6.3.0 (`d1374f8ac74474200d16ef8ecee22c7ae7a51880`) | Pinned by commit SHA. Temurin 25. |

The implementation re-runs the build with the exact pinned set. A version that turns out incompatible is replaced by the newest compatible patch version and recorded in the README.

Alternatives considered:
- Maven 3.10.3, which is newer but very recent.
- JUnit 6, which is newer but outside the accepted ADR.
- Non-shaded `org.wiremock:wiremock`, which risks transitive conflicts with Jackson and Jetty.

### D2. Package layout

```
com.github.denrzv.repertorytranslator
├── domain                  (empty in M0; framework-free)
├── application             (empty in M0; use cases and ports)
├── adapter
│   ├── in.cli              RepertoryCommand (Picocli root), ExitCodes
│   └── out                 (empty in M0; deepl, openai, sqlite, export later)
└── bootstrap               Main (composition root), logging support
```

Empty layers get a `package-info.java` that documents their responsibility. ArchUnit uses a layered architecture with optional layers, so rules about empty layers are valid now and enforced the moment classes appear.

Alternative considered: creating packages only when they get code. That was rejected because the boundary rules then have nothing to anchor to, and the first contributor to a new layer would also have to write its rules.

### D3. CLI structure and exit codes

- `bootstrap.Main.main` builds the Picocli `CommandLine` around `RepertoryCommand` and calls `System.exit` with the code `execute` returns. All logic stays in an `execute(String[], PrintWriter out, PrintWriter err)` path, so in-process tests run without a separate process.
- `RepertoryCommand` uses `mixinStandardHelpOptions` and a version provider that reads the implementation version from the JAR manifest. It falls back to a Maven-filtered resource when running from classes, so tests that don't use the JAR see the same version.
- Exit codes are defined in one `ExitCodes` type: `OK = 0`, `INTERNAL_ERROR = 1`, `USAGE = 2`, matching Picocli's defaults. Later milestones add codes, such as "incomplete run", in this type and document them in the README.
- No arguments: `RepertoryCommand` is a `Callable` that throws a Picocli `ParameterException` ("Missing command") when it is invoked without a subcommand. Picocli's parameter-exception handler then prints the message and usage to stderr with code 2. A plain non-runnable root would instead fail with an execution error and code 1.
- A custom `IExecutionExceptionHandler` prints a one-line message to stderr. It logs the stack trace at DEBUG level, so it is hidden by default.
- Picocli's `--help` and `--version` go to stdout. Errors go to stderr.

### D4. Logging

- SLF4J API in the code, with Logback as the runtime binding. A packaged `logback.xml` defines a single `ConsoleAppender` targeting `System.err`, with root level `WARN` and no file or network appenders.
- Defense-in-depth redaction is done with Logback `MessageConverter` and `ThrowableProxyConverter` subclasses in `bootstrap.logging`. They run a small, unit-tested set of regex rules over the formatted message and the rendered stack trace:
  - `Authorization:` / `Bearer` values
  - `DeepL-Auth-Key` values
  - `sk-`-prefixed keys
  - `api_key`/`auth_key`/`token` query or assignment values
- Redaction is not a substitute for not logging secrets. The primary rule, from AGENTS.md, stays "never log credentials or payloads".
- Logback's own status messages stay silent on a valid configuration. A test asserts that `--help` produces an empty stderr.

Alternative considered: a Logback `TurboFilter` that drops events with secrets. It was rejected because dropping events loses diagnostics, while masking keeps them.

### D5. Architecture rules (ArchUnit)

In `src/test/java/.../architecture/ArchitectureTest.java`:
1. The layered architecture from the `architecture-boundaries` spec, with optional layers.
2. No dependencies between sub-packages of `adapter.out` or between `adapter.in` and `adapter.out`.
3. The domain depends only on `java..` packages, excluding `java.net..`, `java.sql..`, `java.awt..` and `javax.swing..`.
4. Classes outside `..adapter.out..` do not depend on `java.net.http..`, `java.net.URL#openConnection`, `java.net.Socket` or `HttpURLConnection`.
5. No classes in `org.springframework..` are referenced.

Every rule also has a test that evaluates it against a dedicated violating fixture under `src/test/java/.../architecture/fixtures/`. The fixtures sit outside the production import (the import option excludes test classes), so they never pollute the real check.

Banned Maven dependencies are enforced separately by the enforcer `bannedDependencies` rule:
- `org.springframework*`, `org.springframework.boot*`, in all scopes
- `org.eclipse.jetty*`, `io.undertow*`, `org.apache.tomcat*`, in compile and runtime scopes

### D6. Tests and offline guarantee

| Kind | Plugin | Coverage |
|---|---|---|
| Unit (`*Test`) | Surefire | CLI contract in-process, redaction rules, logging stream routing, architecture rules, WireMock smoke |
| Integration (`*IT`) | Failsafe, after `package` | Runs the shaded JAR with `ProcessBuilder` using `${java.home}/bin/java`, and checks help, version, unknown option, no arguments and the empty working directory |

- WireMock binds to `127.0.0.1` on a dynamic port. The HTTP client is built with `HttpClient.Builder.NO_PROXY`, so the agent or corporate proxy set by `JAVA_TOOL_OPTIONS` is bypassed.
- The JAR integration tests run in a JUnit `@TempDir` as the working directory with a scrubbed environment: provider variables are removed and only `PATH` and `JAVA_HOME` are kept. They then assert that the directory is still empty.
- No test reads `DEEPL_API_KEY` or `OPENAI_API_KEY`.

### D7. Packaging

`maven-shade-plugin` produces the main artifact `target/repertory-translator-<version>.jar`. It uses:
- a `ManifestResourceTransformer` that sets `Main-Class` and `Implementation-Version`
- a `ServicesResourceTransformer`
- filters that drop signature files and `module-info.class`

`project.build.outputTimestamp` is set for reproducible archive entries.

Alternatives considered:
- `maven-assembly-plugin` (jar-with-dependencies), which handles service files less well.
- jlink or jpackage, which ADR-001 defers.

### D8. Build checks

`maven-enforcer-plugin` runs in `validate` with these rules:
- `requireJavaVersion [25,)`, with a custom message
- `requireMavenVersion [3.9.6,)`
- `dependencyConvergence`
- `requirePluginVersions`
- `bannedDependencies` (D5)

`maven-compiler-plugin` uses `<release>25</release>` with `-Xlint:all -Werror` for main and test code. `-parameters` is enabled for future reflection-friendly code. UTF-8 is set everywhere.

### D9. CI

`.github/workflows/ci.yml`:
- Triggers: `push` to `main` and `pull_request`.
- Permissions: `contents: read`.
- Concurrency: per-ref cancel-in-progress.
- Matrix: `ubuntu-latest` (x64) and `macos-latest` (arm64). Temurin 25 through `setup-java` with the Maven cache enabled.
- Command: `./mvnw -B -ntp verify`. The job runs with a 20-minute timeout.
- No secrets and no deploy steps.
- Surefire and Failsafe reports are uploaded as artifacts only on failure. That uses `actions/upload-artifact`, pinned by SHA when implemented.

### D10. Repository hygiene

`.gitattributes` forces LF for `mvnw` and `*.sh`, and CRLF for `*.cmd`. `mvnw` is committed with its executable bit. `.gitignore` already covers `target/`.

## Risks / Trade-offs

- [Only Linux x64 was verified locally; Apple Silicon is unverified until CI runs] → The CI matrix includes `macos-latest` arm64. The README lists macOS as "CI-verified" only after a green run. Windows is documented as unverified.
- [Very recent dependency releases may contain regressions] → Every version was exercised in the JDK 25 spike, and D1 avoids the newest lines where a mature one passes. Exact pins make upgrades deliberate.
- [Regex redaction can miss credential formats or over-mask] → It is documented as defense in depth. Patterns are covered by unit tests with positive and negative cases. The primary control is not logging secrets at all.
- [Optional-layer ArchUnit rules pass vacuously while layers are empty] → The non-vacuity fixtures prove each rule can fail.
- [JVM-wide proxy settings from agent environments could route loopback traffic through a proxy] → Tests use `NO_PROXY` explicitly. `http.nonProxyHosts` also covers loopback in the known environments.
- [A shaded JAR can hide duplicate-class conflicts] → The shade plugin's overlap warnings are reviewed during apply. Dependency convergence is enforced before packaging.
- [The enforcer's `dependencyConvergence` may get noisy when Jackson and SQLite arrive in M1] → Conflicts are resolved with explicit `dependencyManagement` entries, never by disabling the rule.

## Migration Plan

This is greenfield, so nothing is migrated. Rollback means reverting the change's commits. CI starts running as soon as the workflow file reaches the branch, without changing repository settings. Making the CI check required on `main` is an owner decision outside this change.

## Open Questions

- Whether to also gate `openspec validate --all --strict` in CI (it needs Node and the OpenSpec CLI). This can be added independently later and does not affect the M0 specs.
