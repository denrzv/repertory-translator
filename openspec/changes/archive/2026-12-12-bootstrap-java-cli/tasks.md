# Tasks

## 1. Build scaffolding

- [x] 1.1 Generate the Maven Wrapper 3.3.4 (`only-script`) for Maven 3.9.16 with the pinned `distributionSha256Sum` from design D1. Commit `mvnw` (executable), `mvnw.cmd` and `.mvn/wrapper/maven-wrapper.properties`, and no `maven-wrapper.jar`. Verify with `./mvnw -v`, which reports Maven 3.9.16 on Java 25, and check that a deliberately wrong checksum in a scratch copy makes the wrapper abort.
- [x] 1.2 Add `.gitattributes` with LF for `mvnw` and `*.sh` and CRLF for `*.cmd`. Verify with `git ls-files --eol mvnw mvnw.cmd`.
- [x] 1.3 Create `pom.xml` (`com.github.denrzv:repertory-translator:0.1.0-SNAPSHOT`, packaging `jar`) with these settings:
  - UTF-8, `maven.compiler.release` 25, `-Xlint:all -Werror`, `-parameters` and `project.build.outputTimestamp`
  - the JUnit BOM 5.14.5 and the dependency versions from design D1, with every plugin version pinned
  - the `architecture.classes.dir=${project.build.outputDirectory}` Surefire system property from design D5
  - verify with `./mvnw -B validate`
- [x] 1.4 Configure `maven-enforcer-plugin` 3.7.0 with the rules from design D8:
  - `requireJavaVersion [25,)` with a custom message, `requireMavenVersion`, `dependencyConvergence`, `requirePluginVersions`
  - `bannedDependencies`: Spring in all scopes; Jetty, Undertow and Tomcat in compile/runtime scope
  - verify that `./mvnw validate` passes on JDK 25
  - only if a JDK older than 25 is installed locally: verify that the build fails with the Java 25 message, using the invocation in the design appendix; otherwise record "not run: no older JDK available" in the review summary

## 2. Architecture skeleton and rules

- [x] 2.1 Create the package layout from design D2 under `src/main/java/com/github/denrzv/repertorytranslator/`. Give the empty layers `package-info.java` files that state each layer's responsibility and allowed dependencies. Verify `./mvnw -B compile` passes with warnings as errors.
- [x] 2.2 Add `ArchitectureTest` with these parts from design D5:
  - the path-based import of `architecture.classes.dir`, with a guard that fails on an empty import or a missing `bootstrap.Main`
  - package placement (rule 0)
  - layered architecture with optional layers
  - no adapter-to-adapter dependencies
  - framework-free domain
  - network APIs only in `adapter.out`
  - no Spring
  - the standard-stream and `printStackTrace` rule from D4a
  - verify `./mvnw -B test -Dtest=ArchitectureTest` passes, and that pointing the property at an empty directory makes the guard fail
- [x] 2.3 Add violating fixtures, with a non-vacuity test per rule that imports its fixtures explicitly and asserts at least one violation. The fixtures:
  - a class in the test-only package `misplaced.fixture`, outside the base package
  - a class directly in the base package
  - one fixture for each dependency, network, framework and standard-stream rule
  - verify that all non-vacuity tests pass, and that no fixture class appears in the production import (the guard test lists the imported classes)

## 3. CLI contract and protected diagnostic channel

- [x] 3.1 Add `adapter.in.cli.ExitCodes` (`OK = 0`, `INTERNAL_ERROR = 1`, `USAGE = 2`) and the `RepertoryCommand` Picocli root command with standard help/version options, a version provider (manifest first, then a filtered resource) and the "missing command" usage error from design D3. Verify it compiles and the ArchUnit rules still pass.
- [x] 3.2 Implement `bootstrap.logging.Redactor` (masking rules shared with logging, design D4/D4a) and `RedactingWriter`. Verify with unit tests: each credential pattern is masked; ordinary text such as rubric labels, file paths and option names is unchanged; and masking works for text written in fragments that spans a line flush.
- [x] 3.3 Add `bootstrap.Main` as the composition root, with these parts:
  - a testable `execute(args, out, err)` that wraps `err` in `RedactingWriter` and wires it into Picocli
  - a custom `IParameterExceptionHandler` that names unknown options without their `=value`, and echoes positional arguments only through the `Redactor`
  - a custom `IExecutionExceptionHandler` that prints one generic line with the exception type only and logs the full exception at DEBUG
  - a top-level `Throwable` catch in `main` that routes to the same handler
  - verify with `./mvnw -B compile`, and that the standard-stream ArchUnit rule passes with `Main` as the only exception
- [x] 3.4 Add in-process tests for every `cli-contract` scenario:
  - `--help`, `-h`, `--version` and `-V` each give stdout output, **empty stderr** and exit 0; `-V` output equals `--version` output and matches the project version
  - `--bogus` and `frobnicate` give stderr only and exit 2
  - no arguments gives stderr usage and exit 2
  - an injected failing command gives exit 1 and exactly one stderr line, which names the exception type and contains no message or stack trace
  - verify with `./mvnw -B test`
- [x] 3.5 Add in-process tests for the credential-protection scenarios in `diagnostic-logging`:
  - `repertory sk-proj-ABCDEFGHIJKLMNOPQRSTUV` masks the token
  - `repertory --api-key=hunter2-not-key-shaped` names `--api-key` but not the value
  - an injected failure whose message contains `Bearer abc123SECRETxyz` leaks neither the token nor the message
  - verify with `./mvnw -B test`
- [x] 3.6 Document in `README.md`:
  - the exit-code table and the stdout/stderr contract
  - the diagnostic-channel policy: option values are never echoed, internal errors show only the exception type, and debug details come from `-Drepertory.log.level=DEBUG`
  - the documented residual risk for non-key-shaped positional secrets
  - verify that the documented codes match `ExitCodes`

## 4. Diagnostic logging

- [x] 4.1 Add `src/main/resources/logback.xml`: one stderr console appender, root level `${repertory.log.level:-WARN}`, no file or network appenders, and redacting message and throwable converters that delegate to `Redactor`. Verify that `--help` and `--version` produce empty stderr in the in-process tests.
- [x] 4.2 Add logging behavior tests:
  - a WARN event appears on stderr and not on stdout
  - an INFO event is suppressed by default
  - a DEBUG event appears when `repertory.log.level=DEBUG`
  - at DEBUG, an exception message containing a DeepL key is masked in the rendered stack trace
  - no log file is created
  - verify with `./mvnw -B test`
- [x] 4.3 Document the logging defaults, the `repertory.log.level` property and the rule "never log credentials; redaction is defense in depth" in `README.md`. Verify that the README states where to find the default `logback.xml`.

## 5. Packaging and offline test foundation

- [x] 5.1 Configure `maven-shade-plugin` 3.6.2 to produce the executable `target/repertory-translator-<version>.jar` (manifest transformer with `Main-Class` and `Implementation-Version`, a services transformer, and signature and `module-info` filters). Verify `./mvnw -B package` and `java -jar target/repertory-translator-0.1.0-SNAPSHOT.jar --help` exits 0, and review the shade overlap warnings.
- [x] 5.2 Add `CliJarIT` (Failsafe 3.5.6), which runs the shaded JAR with `${java.home}/bin/java` in a `@TempDir` with a scrubbed environment (`PATH`, `JAVA_HOME` and `HOME` only). It covers:
  - `--help`, `-V` and `--version`, each with empty stderr
  - `--bogus`, `--api-key=hunter2-not-key-shaped` (value not echoed) and no arguments
  - "working directory remains empty"
  - verify with `./mvnw -B verify`, which reports the IT results
- [x] 5.3 Add `WireMockSmokeTest`: WireMock on `127.0.0.1` with a dynamic port, a `java.net.http.HttpClient` built with `NO_PROXY`, an asserted stubbed response, and exactly one recorded request. Verify with `./mvnw -B test -Dtest=WireMockSmokeTest`.
- [x] 5.4 Add a "Build and run" section to `README.md`:
  - JDK 25 prerequisite, `./mvnw verify` and `java -jar target/repertory-translator-<version>.jar --help`
  - a "Verification guarantees" subsection that separates credential-free verification (all platforms) from network-isolated verification (Linux CI only), and lists macOS, Windows and local runs as not isolated
  - no environment-specific troubleshooting
  - verify by running the documented commands as written

## 6. Continuous integration and delivery workflow

- [x] 6.1 Add `.github/workflows/ci.yml` (design D9):
  - triggers: `push` to `main` and `pull_request` with default types, which include drafts; `permissions: contents: read`; per-ref concurrency
  - matrix: `ubuntu-latest` and `macos-latest`; Temurin 25 through SHA-pinned `actions/setup-java` v6.3.0 with the Maven cache; SHA-pinned `actions/checkout` v7.0.1
  - steps: `./mvnw -B -ntp verify` with a 20-minute timeout, and test reports uploaded only on failure through a SHA-pinned `actions/upload-artifact`
  - verify the workflow YAML parses, that every `uses:` is pinned to a 40-character SHA, and that no secret is referenced
- [x] 6.2 Add the Linux-only isolated re-verification step from design D6 (namespace with only loopback, failing preflight, then `./mvnw -o verify` as the runner user). Verify the snippet locally in a Linux namespace where possible (root container: isolation preflight fails as expected and offline verify passes), and record that the `sudo`/`setpriv` handling is confirmed by task 6.4.
- [x] 6.3 Add a "Troubleshooting environments" section to `docs/development-workflow.md` with the cloud `/etc/mavenrc` / `MAVEN_SKIP_RC` note and the optional older-JDK check from the design appendix. The "Apply and review" draft-pull-request sequence (design D11) was already aligned during planning. Verify that the doc still matches D11 and that the README contains no environment-specific notes.
- [x] 6.4 Push the branch and open a **draft** pull request referencing #1 (authorized by the owner through review finding MAJOR-01). Confirm that both matrix jobs and the isolated Linux step pass. Record the run URL and per-job results in the pull request description. If the isolated step fails for runner reasons, switch to the Docker `--network none` fallback from D6 and re-run.

## 7. Final verification

- [x] 7.1 Run `./mvnw -B -ntp clean verify` locally on JDK 25 from a clean `target/`. Record the command, Maven/Java versions and test counts (unit and IT) in the change review summary.
- [x] 7.2 Check the M0 exclusions:
  - no source adapters, migrations, SQLite, Jackson, provider code or Spring in `pom.xml` or `src/`
  - no dataset, credential or generated output files tracked (`git status`, `git ls-files`)
  - verify by inspecting the diff and running `./mvnw dependency:tree`
- [x] 7.3 Run `openspec validate bootstrap-java-cli --strict`, then review the diff against issue #1's acceptance criteria and each spec scenario, with the draft pull request's CI results as evidence. Record unmet items and the documented limitations (Linux-only isolation, unverified Windows, non-key-shaped positional secrets) in the review summary.

## 8. Secret scanning (Gitleaks, design D12)

- [x] 8.1 Add `.gitleaks.toml` with `[extend] useDefault = true`, no disabled rules, no path exclusions and a commented file-and-value allowlist template. Verify that `gitleaks git --config .gitleaks.toml --redact .` over the full branch history reports no leaks, so the existing synthetic fixtures need no exceptions.
- [x] 8.2 Add `scripts/verify-secret-scanning.sh`, which generates random synthetic secrets and checks in temporary repositories: clean pass, detection of deleted secrets in `src/test` and `openspec` by default rules, pre-commit blocking, redaction of console output and JSON report, and the scope of both exception forms. Verify that it passes with Gitleaks 8.30.1, fails when the binary is missing, and fails when a scratch copy of the config excludes `src/test` and `openspec`.
- [x] 8.3 Add `.github/workflows/secret-scan.yml`: `push` and `pull_request` triggers, `contents: read`, SHA-pinned `actions/checkout` with `fetch-depth: 0`, the pinned Gitleaks 8.30.1 binary checked against its SHA-256, the self-test, then the redacted full-history scan. Verify the YAML parses, every `uses:` is pinned to a 40-character SHA, no secret is referenced, the run steps pass when executed locally, a wrong checksum aborts the install, and the scan command exits non-zero with `REDACTED` output on a temporary repository that contains a synthetic token.
- [x] 8.4 Add `.pre-commit-config.yaml` with the upstream `gitleaks` hook pinned to commit `83d9cd684c87d95d656c1458ef04895a7f1cbd8e` (`# frozen: v8.30.1`). Verify that `pre-commit run gitleaks --all-files` passes on the repository, and that in a temporary repository with the hook installed, committing a staged synthetic AWS key is rejected with the value redacted.
- [x] 8.5 Document installation, local commands, the pre-commit hook, redaction and the exception policy in `README.md`; add the secret-scanning rules to `AGENTS.md` and the hook setup to `docs/development-workflow.md`. Update the `build-verification` delta spec, the design (D12) and the proposal. Verify with `openspec validate bootstrap-java-cli --strict`.
- [x] 8.6 Push to the pull-request branch and confirm that the `Secret scan` workflow passes on both the push and the pull-request runs. Record the run URLs in the pull request description. Evidence for commit `f18c826`: Secret scan push run 48967719425 and pull_request run 48967722973 succeeded, and CI run 48967723044 succeeded (https://github.com/denrzv/repertory-translator/actions/runs/<id>).

## 9. Independent review findings

- [x] 9.1 MAJOR-01: mask quoted authorization values and single-quoted secret assignments in `Redactor` (design D4), with the quotes kept and the whole quoted span masked. Add regression tests in `RedactorTest` (double- and single-quoted headers, JSON-quoted names, scheme followed by a quoted token, single-quoted assignments with spaces and separators, escaped quotes, an unterminated quote, idempotence, unchanged ordinary quoted text), `CliContractTest` (quoted values in a positional argument) and `LoggingBehaviourTest` (quoted values in log messages). Verify that the new tests fail against the previous `Redactor` (15 failures) and pass with the fix.
- [x] 9.2 MINOR-01: in `ArchitectureTest`, convert the code-source location with `URL.toURI()` instead of `URL.getPath()`. Verify with `./mvnw -B test -Dtest='Architecture*'`.
- [x] 9.3 MINOR-02: add the slice rule "distinct inbound adapters do not depend on each other" next to the outbound rule, with the production check in `ArchitectureTest` and the violating fixture `fixtures.arch.adapter.in.watch.WatchUsesBatch` → `fixtures.arch.adapter.in.batch.BatchAdapter` in the non-vacuity test. Verify that the non-vacuity test fails when the rule targets the wrong packages, and that the spec has scenarios for both slice rules.
- [x] 9.4 Run `./mvnw -B -ntp clean verify`, `openspec validate --all --strict`, `gitleaks git --redact .` and `scripts/verify-secret-scanning.sh`, push, and confirm that the `CI` and `Secret scan` checks pass. Record the evidence in the pull request description.

## Workflow follow-up

- The second agent performs the read-only implementation review on the draft pull request, as described in `docs/development-workflow.md`. Resolve the findings, and CI re-runs on each push.
- After owner approval, archive the change with `openspec-archive-change`, sync the specs, run `openspec validate --all --strict` and `./mvnw verify`, and push. CI re-runs on the archived state.
- The owner marks the pull request ready for review and merges.
