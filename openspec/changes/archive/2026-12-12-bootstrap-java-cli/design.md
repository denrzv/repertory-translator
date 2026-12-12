# Design

## Context

The repository holds the approved planning baseline, accepted ADRs (ADR-001: Java 25 CLI, Maven Wrapper, Picocli, SLF4J/Logback, JUnit 5, AssertJ, WireMock, ArchUnit, GitHub Actions) and an empty OpenSpec spec set. There is no `pom.xml`, source tree or CI. The proposal covers motivation and scope. The specs `cli-contract`, `diagnostic-logging`, `architecture-boundaries` and `build-verification` define the required behavior.

Constraints that shape the approach:
- Single Maven module with ports and adapters, plain constructor wiring, and no Spring or servers (ADR-001, AGENTS.md).
- macOS Apple Silicon is the primary development platform. Linux is used for CI and cloud agents.
- Default tests are offline. Developer, corporate or agent environments may set JVM-wide proxy properties (for example through `JAVA_TOOL_OPTIONS`), so tests must bypass system proxies explicitly when talking to loopback stubs.
- Credentials and payloads must never reach logs or the terminal (AGENTS.md "Data and API safety"). CLI diagnostics are therefore treated as an output channel with the same protection as logs.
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
- JDK 21 fails `requireJavaVersion` with "Detected JDK … is version 21 … not in the allowed range [25,)".
- A full `./mvnw -o verify` passed inside a Linux network namespace with only loopback up, while the preflight's external DNS lookup failed (see D6).

| Component | Version | Notes |
|---|---|---|
| Maven (via wrapper) | 3.9.16 | Mature line. 3.10.3 also passed but was released 2026-12-07, so it waits for a later, deliberate upgrade. Maven 4 is still a release candidate. |
| Maven Wrapper | 3.3.4, `only-script` | No committed `maven-wrapper.jar`. Distribution SHA-256 pinned (`5af3b743dd8b876b5c45da33b676251e5f1687712644abb4ee519ca56e1d89ce`, derived from an archive matching Apache's published SHA-512). |
| Picocli | 4.7.7 | No annotation processor needed (no native-image). |
| SLF4J API | 2.0.19 | Aligned with what `logback-classic` 1.6.8 declares. In the spike, 2.0.20 failed `dependencyConvergence`. |
| Logback Classic | 1.6.8 | Compile scope, because the redacting converters (D4) extend Logback classes. ArchUnit keeps Logback types out of every layer except `bootstrap`. |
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
- Picocli's `--help` and `--version` go to stdout. Errors go to stderr through the protected diagnostic channel (D4a).
- A custom `IExecutionExceptionHandler` prints exactly one generic line: `repertory: internal error (<ExceptionSimpleName>); rerun with -Drepertory.log.level=DEBUG for details`. It never prints `getMessage()`, causes or stack traces. The full exception is logged at DEBUG level through Logback, so the redacting converters (D4) apply.
- `Main.main` also catches any `Throwable` that escapes `execute` (for example a failure while the logging framework starts) and routes it to the same handler, so no JVM default stack trace reaches the terminal.

### D4. Logging

- SLF4J API in the code, with Logback as the runtime binding. A packaged `logback.xml` defines a single `ConsoleAppender` targeting `System.err`, with root level `${repertory.log.level:-WARN}` and no file or network appenders. The level is the only externally controllable setting.
- Defense-in-depth redaction is done with Logback `MessageConverter` and `ThrowableProxyConverter` subclasses in `bootstrap.logging`. They run a small, unit-tested set of regex rules over the formatted message and the rendered stack trace:
  - `Authorization:` / `Bearer` values
  - `DeepL-Auth-Key` values
  - `sk-`-prefixed keys
  - `api_key`/`auth_key`/`token`/`secret`/`password` query or assignment values
  - quoted values of the authorization header and of those parameters, in double or single quotes and with quoted names as in JSON (`"Authorization": "Basic …"`, `password='a b'`). The quoted span is masked as a whole up to its closing quote on the same line, honouring backslash escapes, and the quotes are kept. This rule runs first, so a scheme, space, comma or semicolon inside the quotes cannot end the masked span early (review finding MAJOR-01). An unterminated quote falls back to the unquoted rules. All rules are idempotent.
- Redaction is not a substitute for not logging secrets. The primary rule, from AGENTS.md, stays "never log credentials or payloads".
- Logback's own status messages stay silent on a valid configuration. A test asserts that `--help` produces an empty stderr.

Alternative considered: a Logback `TurboFilter` that drops events with secrets. It was rejected because dropping events loses diagnostics, while masking keeps them.

### D4a. Protected diagnostic channel

Picocli echoes rejected arguments verbatim. The spike showed `Unknown option: '--api-key=sk-proj-…'` and `Unmatched argument at index 0: 'sk-proj-…'` on stderr. Logger-level redaction alone therefore does not cover CLI diagnostics. The approach:

- One `Redactor` in `bootstrap.logging` holds the masking rules. It is used by the Logback converters and by a `RedactingWriter`, a `PrintWriter` decorator that masks complete lines before they are written.
- `Main` creates the only stderr writer as `RedactingWriter(System.err)` and passes it to Picocli (`CommandLine.setErr`) and to both exception handlers. stdout is a plain writer used only for help, version and, later, command results.
- A custom `IParameterExceptionHandler` builds the message itself instead of reusing Picocli's text:
  - Unknown options are reported by name, and any `=value` part is replaced with `[REDACTED]`, whatever it looks like.
  - Unmatched positional arguments are echoed, but only through the `Redactor`, so key-shaped tokens are masked.
  - Usage help follows on the same channel, with exit code 2.
- ArchUnit enforces the channel: no production class except `bootstrap.Main` may access `System.out`, `System.err`, `System.console()` or call `Throwable.printStackTrace`. That rule has its own violating fixture.

Arbitrary secrets that are not key-shaped and not attached to an option (`repertory hunter2`) cannot be recognized. They are echoed through the `Redactor` unchanged. This residual risk is documented. The mitigation is that M0 has no option that takes a secret, and later options must take credentials only from environment variables (AGENTS.md).

Alternatives considered:
- Suppressing all argument echoes. That was rejected because it makes usage errors hard to diagnose, and `cli-contract` requires naming the offending argument.
- Redirecting `System.err` with `System.setErr`. That was rejected as global, hidden behavior that also affects third-party libraries and tests.

### D5. Architecture rules (ArchUnit)

In `src/test/java/.../architecture/ArchitectureTest.java`:

**Import.** Classes are imported from the production output directory itself, not by package name. Surefire passes `${project.build.outputDirectory}` as the system property `architecture.classes.dir`, and the test calls `new ClassFileImporter().importPath(dir)`. A class compiled into any package, including outside `com.github.denrzv.repertorytranslator`, is therefore analyzed. A guard assertion fails the test when the import is empty or lacks `bootstrap.Main`, which catches a wrong or missing path. Code-source locations are converted with `URL.toURI()`, never `URL.getPath()`, which keeps percent-escapes and breaks on paths with spaces, non-ASCII characters or Windows drive letters (review finding MINOR-01).

Rules:
0. Package placement: every imported class resides in `..repertorytranslator.(domain|application|adapter.in|adapter.out|bootstrap)..`. Base-package and foreign-package classes fail. `package-info` classes are included, so they must sit in a layer too.
1. The layered architecture from the `architecture-boundaries` spec, with optional layers.
2. No dependencies between `adapter.in` and `adapter.out` (layer rule), and none between distinct sub-packages of `adapter.in` or between distinct sub-packages of `adapter.out` (two slice rules, review finding MINOR-02).
3. The domain depends only on `java..` packages, excluding `java.net..`, `java.sql..`, `java.awt..` and `javax.swing..`.
4. Classes outside `..adapter.out..` do not depend on `java.net.http..`, `java.net.URL#openConnection`, `java.net.Socket` or `HttpURLConnection`.
5. No classes in `org.springframework..` are referenced.
6. Standard streams: see D4a.

Every rule also has a test that evaluates it against a dedicated violating fixture. The fixtures are test classes in `target/test-classes`, so they are never part of the production import. Each non-vacuity test imports its fixture classes explicitly with `importClasses(...)`. The placement fixture is a class in the test-only package `misplaced.fixture`, outside the base package, and a second one sits directly in the base package.

Banned Maven dependencies are enforced separately by the enforcer `bannedDependencies` rule:
- `org.springframework*`, `org.springframework.boot*`, in all scopes
- `org.eclipse.jetty*`, `io.undertow*`, `org.apache.tomcat*`, in compile and runtime scopes

### D6. Tests and offline guarantee

| Kind | Plugin | Coverage |
|---|---|---|
| Unit (`*Test`) | Surefire | CLI contract in-process, redaction rules, logging stream routing, architecture rules, WireMock smoke |
| Integration (`*IT`) | Failsafe, after `package` | Runs the shaded JAR with `ProcessBuilder` using `${java.home}/bin/java`, and checks help, version, unknown option, no arguments and the empty working directory |

Two guarantees are kept separate.

**Credential-free (all platforms, every `./mvnw verify`).**
- No test reads `DEEPL_API_KEY` or `OPENAI_API_KEY`.
- The JAR integration tests run in a JUnit `@TempDir` as the working directory with a scrubbed environment: only `PATH`, `JAVA_HOME` and `HOME` are kept. They then assert that the directory is still empty.
- WireMock binds to `127.0.0.1` on a dynamic port, and the HTTP client is built with `HttpClient.Builder.NO_PROXY`, so any JVM-wide proxy configuration is bypassed.

This proves that tests do not need credentials. It does not prove that they make no external connections.

**Network-isolated (Linux CI only).** After the normal online `verify` step has filled the Maven cache, the Linux job re-runs the build inside a network namespace that has only loopback:

```sh
RUNNER_HOME="$HOME" sudo --preserve-env=JAVA_HOME,RUNNER_HOME unshare --net -- sh -ec '
  ip link set lo up
  if getent hosts repo.maven.apache.org || curl -sS --max-time 5 https://repo.maven.apache.org >/dev/null 2>&1; then
    echo "isolation preflight failed: external network reachable" >&2; exit 1
  fi
  exec setpriv --reuid="$SUDO_UID" --regid="$SUDO_GID" --init-groups env HOME="$RUNNER_HOME" ./mvnw -o -B -ntp verify'
```

- `sudo` is needed because Ubuntu 24.04 runners restrict unprivileged user namespaces. `sudo` resets `HOME` and `PATH`, so the runner's home travels in `RUNNER_HOME`, and `JAVA_HOME` (set by `setup-java`) selects the JDK for `mvnw`. Privileges are dropped back to the runner user before Maven starts, so the build uses the runner's `~/.m2` and file ownership in `target/` is unchanged.
- The spike ran this sequence (as root, without `setpriv`) in a Linux container. External DNS failed, and `./mvnw -o verify` passed, including the WireMock loopback test and the packaged-JAR ITs. The exact `sudo`/`setpriv` environment handling is confirmed on the first draft-PR CI run.
- Fallback, if namespaces are unavailable on the runner: `docker run --network none` with a digest-pinned Temurin 25 image that mounts the workspace and `~/.m2`. This is CI-only and adds no product infrastructure.

**Not isolated.**
- macOS: there is no supported, unprivileged per-process network sandbox (`sandbox-exec` is deprecated).
- Windows, and local developer runs on any OS.

These runs are credential-free only. The limitation is stated in the README and in `docs/development-workflow.md`.

Alternatives considered:
- A JVM-level guard (a custom `ProxySelector` or `SocketImplFactory`). That was rejected because it is bypassable by native code and child processes, and adds hidden global behavior. The `SecurityManager` is gone in Java 25.
- Isolating only the unit tests. That was rejected because the packaged-JAR ITs are the most realistic offline check.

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
- Triggers: `push` to `main` and `pull_request` with the default activity types (`opened`, `synchronize`, `reopened`). These include draft pull requests, which is how implementation branches get CI before review (D11). A push to a feature branch without a pull request intentionally does not trigger CI, which avoids double runs.
- Permissions: `contents: read`.
- Concurrency: per-ref cancel-in-progress.
- Matrix: `ubuntu-latest` (x64) and `macos-latest` (arm64). Temurin 25 through `setup-java` with the Maven cache enabled.
- Command: `./mvnw -B -ntp clean verify`. The job runs with a 20-minute timeout. `clean` is included so the online step also resolves `maven-clean-plugin`, which the offline `clean verify` in the isolated step needs. The first CI run failed offline without it.
- The Linux job adds the isolated re-verification step from D6.
- No secrets and no deploy steps.
- Surefire and Failsafe reports are uploaded as artifacts only on failure. That uses `actions/upload-artifact`, pinned by SHA when implemented.

### D10. Repository hygiene

`.gitattributes` forces LF for `mvnw` and `*.sh`, and CRLF for `*.cmd`. `mvnw` is committed with its executable bit. `.gitignore` already covers `target/`.

### D11. Delivery workflow and CI sequencing

The earlier task "push and confirm CI" contradicted the triggers, because a branch push alone runs nothing. The workflow is:

1. Apply on the feature branch and run local verification.
2. Push and open a **draft** pull request referencing #1. That triggers CI on both platforms, including the isolated Linux step.
3. Record the CI run URL and per-job results in the pull request description and the change's review summary. They are not recorded in the README, where they would go stale and need a follow-up commit.
4. The independent read-only review happens on the draft pull request, with CI evidence available. Then the findings are resolved, with CI re-running on each push.
5. After owner approval: archive, sync specs, revalidate, and push. CI runs again on the archived state.
6. Mark the pull request ready for review. The owner merges.

`docs/development-workflow.md` ("Apply and review") was updated during planning to reflect this sequence. Opening the draft pull request is part of applying the change and was authorized by the owner's review finding MAJOR-01. Marking it ready and merging remain owner decisions.

### D12. Secret scanning (Gitleaks)

Secret scanning is defense in depth. The primary controls stay the same: credentials come only from environment variables, `.gitignore` excludes working files, and diagnostics are redacted (D4a).

- **Scanner and version.** Gitleaks 8.30.1, the same version in CI and locally. CI downloads the official `linux_x64` release archive and checks it against a pinned SHA-256 taken from the release's checksums file. The pre-commit hook pins the immutable commit of tag `v8.30.1` (`83d9cd684c87d95d656c1458ef04895a7f1cbd8e`, `# frozen: v8.30.1`). Upgrades change the version, the checksum and the hook commit together.
- **Why not `gitleaks-action`.** It needs a GitHub token for pull-request scans and a license key for organization-owned repositories, and it pins the scanner only indirectly. Running the checksum-verified binary needs no secret and only `contents: read`.
- **Workflow** (`.github/workflows/secret-scan.yml`), separate from `ci.yml` so a leak is reported independently of build results:
  - Triggers: every `push` (any branch) and every `pull_request` with the default activity types, including drafts. Unlike `ci.yml`, feature-branch pushes are scanned too, so a leak is caught before a pull request exists. The job is short, so the double run on pull-request branches is acceptable.
  - `permissions: contents: read`, per-ref concurrency, no secrets, a 10-minute timeout.
  - `actions/checkout` pinned by SHA (v7.0.1) with `fetch-depth: 0` and `persist-credentials: false`. The scan covers the full history reachable from the checked-out commit, so a secret that was committed and later deleted is still found. Other branches are not scanned from a pull request; each branch is scanned by its own push.
  - Steps: install the pinned binary, run the self-test (below), then `gitleaks git --config .gitleaks.toml --redact --verbose --no-banner .`. Gitleaks exits non-zero on any finding, which fails the job and the pull-request check.
- **Configuration** (`.gitleaks.toml`): `[extend] useDefault = true` keeps the full default rule set. No rule is disabled and no directory is excluded; `src/test`, `openspec`, `docs` and `examples` are scanned.
- **Redaction.** Every invocation uses `--redact` (100%), in CI, in the pre-commit hook (the upstream hook entry passes it) and in the self-test. Console output and reports show `REDACTED` instead of values.
- **Synthetic test credentials.** Tests prefer values that do not match a real credential format; the existing M0 fixtures (`sk-proj-ABCDEFGHIJKLMNOPQRSTUV`, `Bearer abc123SECRETxyz`, `0123abcd-0000-0000-0000-000000000000:fx`) produce no findings, so no exception exists today. When a realistic value is needed, the allowed exceptions are, in order of preference: an inline `gitleaks:allow` comment on that one line, with a comment stating the value is synthetic; or an `[[allowlists]]` entry in `.gitleaks.toml` with a `description`, `condition = "AND"`, one exact file path and the exact value. Path-only, directory-wide or rule-disabling exceptions are not allowed. Each exception is reviewed in its pull request.
- **Self-test** (`scripts/verify-secret-scanning.sh`, run in CI before the scan and locally on demand). In throwaway repositories under a temporary directory, with secrets generated at random on every run (so the script contains none), it checks that the configuration extends the default rules and disables none, and that:
  - a clean repository passes;
  - a format-valid AWS key in `src/test` and a GitHub token in `openspec/` are found by the default rules after being deleted in a later commit;
  - pre-commit mode blocks a staged secret;
  - secret values appear in neither console output nor the JSON report;
  - `gitleaks:allow` exempts only its own line, and the file-and-value allowlist exempts only the exact value in the exact file.

  Detections are asserted on a distinct exit code (3), so a Gitleaks error cannot be mistaken for a detection. Like the isolation preflight (D6), the self-test keeps the scan from passing vacuously: a directory-wide allowlist for `src/test` or `openspec` makes it fail.
- **Local integration** (`.pre-commit-config.yaml`): the upstream `gitleaks` hook (`gitleaks git --pre-commit --redact --staged --verbose`), which pre-commit builds from the pinned commit. Installing it is recommended, not enforced; CI is the gate.

## Risks / Trade-offs

- [Only Linux x64 was verified locally; Apple Silicon is unverified until CI runs] → The CI matrix includes `macos-latest` arm64. The README lists macOS as "CI-verified" only after a green run. Windows is documented as unverified.
- [Very recent dependency releases may contain regressions] → Every version was exercised in the JDK 25 spike, and D1 avoids the newest lines where a mature one passes. Exact pins make upgrades deliberate.
- [Regex redaction can miss credential formats or over-mask] → It is documented as defense in depth. Patterns are covered by unit tests with positive and negative cases. The primary control is not logging secrets at all.
- [A positional secret that is not key-shaped (`repertory hunter2`) is echoed in parser errors] → Accepted residual risk, documented. No M0 option accepts secrets, and credentials come only from environment variables.
- [The isolated CI step depends on runner details (`sudo`, AppArmor user-namespace restrictions, `setpriv`)] → The isolation preflight fails loudly rather than passing vacuously. A Docker `--network none` fallback is defined in D6.
- [Network isolation covers Linux CI only] → Documented limitation. macOS, Windows and local runs are credential-free but not isolated.
- [Optional-layer ArchUnit rules pass vacuously while layers are empty] → The non-vacuity fixtures prove each rule can fail.
- [JVM-wide proxy settings could route loopback traffic through a proxy] → Tests use `NO_PROXY` explicitly.
- [A shaded JAR can hide duplicate-class conflicts] → The shade plugin's overlap warnings are reviewed during apply. Dependency convergence is enforced before packaging.
- [Secret scanning misses credentials that match no default rule, such as a non-key-shaped password] → It is defense in depth, not the primary control. Credentials stay in environment variables, and `.gitignore` excludes `.env` files and working data.
- [A secret pushed to a branch is exposed before CI reports it] → The pre-commit hook catches it locally before the commit. A leak found by CI means rotating the credential; rewriting history is an owner decision.
- [Exceptions can grow into blanket exclusions] → Only line-level or file-and-value exceptions are allowed, each documented and reviewed. The self-test fails if `src/test` or `openspec` is excluded.
- [The enforcer's `dependencyConvergence` may get noisy when Jackson and SQLite arrive in M1] → Conflicts are resolved with explicit `dependencyManagement` entries, never by disabling the rule.

## Migration Plan

This is greenfield, so nothing is migrated. Rollback means reverting the change's commits. CI first runs when the draft pull request is opened (D11). No repository settings change. Making the CI check required on `main` is an owner decision outside this change.

## Open Questions

- Whether to also gate `openspec validate --all --strict` in CI (it needs Node and the OpenSpec CLI). This can be added independently later and does not affect the M0 specs.

## Appendix: environment-specific notes (non-normative)

These notes help in particular development environments. They are not requirements and do not change the specs.

- **Claude Code cloud environment (`repertory-translator`).** Its setup script installs OpenJDK 25 and writes `/etc/mavenrc` with `JAVA_HOME` pointing at JDK 25, because the container's inherited `JAVA_HOME` points at JDK 21. Consequently, Maven ignores a `JAVA_HOME` override there unless `MAVEN_SKIP_RC=true` is set. The container also sets JVM proxy properties through `JAVA_TOOL_OPTIONS`; the explicit `NO_PROXY` in tests makes this harmless.
- **Negative JDK check.** Running the build on an older JDK to see the enforcer message is a manual, optional check. It runs only where such a JDK is installed (for example `JAVA_HOME=/path/to/jdk-21 ./mvnw validate`, plus `MAVEN_SKIP_RC=true` where an `mavenrc` file pins the JDK, as in the cloud environment above). Otherwise it is recorded as "not run". The enforcer rule itself is always active.
- These notes go into a "Troubleshooting environments" section of `docs/development-workflow.md`, not into the README's general build instructions.

