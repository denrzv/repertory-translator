# Tasks

## 1. Build scaffolding

- [ ] 1.1 Generate the Maven Wrapper 3.3.4 (`only-script`) for Maven 3.9.16 with the pinned `distributionSha256Sum` from design D1. Commit `mvnw` (executable), `mvnw.cmd` and `.mvn/wrapper/maven-wrapper.properties`, and no `maven-wrapper.jar`. Verify with `./mvnw -v`, which reports Maven 3.9.16 on Java 25.
- [ ] 1.2 Add `.gitattributes` with LF for `mvnw` and `*.sh` and CRLF for `*.cmd`. Verify with `git ls-files --eol mvnw mvnw.cmd`.
- [ ] 1.3 Create `pom.xml` (`com.github.denrzv:repertory-translator:0.1.0-SNAPSHOT`, packaging `jar`) with these settings:
  - UTF-8, `maven.compiler.release` 25, `-Xlint:all -Werror`, `-parameters` and `project.build.outputTimestamp`
  - the JUnit BOM 5.14.5 and the dependency versions from design D1, with every plugin version pinned
  - verify with `./mvnw -B validate`
- [ ] 1.4 Configure `maven-enforcer-plugin` 3.7.0 with the rules from design D8:
  - `requireJavaVersion [25,)` with a custom message, `requireMavenVersion`, `dependencyConvergence`, `requirePluginVersions`
  - `bannedDependencies`: Spring in all scopes; Jetty, Undertow and Tomcat in compile/runtime scope
  - verify that `MAVEN_SKIP_RC=true JAVA_HOME=<jdk21> ./mvnw validate` fails with the Java 25 message, and that `./mvnw validate` on JDK 25 passes

## 2. Architecture skeleton and rules

- [ ] 2.1 Create the package layout from design D2 under `src/main/java/com/github/denrzv/repertorytranslator/`. Give the empty layers `package-info.java` files that state each layer's responsibility and allowed dependencies. Verify `./mvnw -B compile` passes with warnings as errors.
- [ ] 2.2 Add `ArchitectureTest` with the rules from design D5: layered architecture with optional layers, no adapter-to-adapter dependencies, framework-free domain, network APIs only in `adapter.out`, and no Spring. Verify `./mvnw -B test -Dtest=ArchitectureTest` passes.
- [ ] 2.3 Add violating fixtures under `src/test/java/.../architecture/fixtures/`, with a test per rule asserting that the rule reports at least one violation against its fixture. Keep the fixtures out of the production import. Verify that all non-vacuity tests pass and that the production rule tests still pass.

## 3. CLI contract

- [ ] 3.1 Add `adapter.in.cli.ExitCodes` (`OK = 0`, `INTERNAL_ERROR = 1`, `USAGE = 2`) and the `RepertoryCommand` Picocli root command with standard help/version options, a version provider (manifest first, then a filtered resource) and the "missing command" usage error from design D3. Verify it compiles and the ArchUnit rules still pass.
- [ ] 3.2 Add `bootstrap.Main` as the composition root. It has a testable `execute(args, out, err)` that returns the exit code, plus a custom execution-exception handler that prints a one-line message to stderr and logs the stack trace at DEBUG. Verify with `./mvnw -B compile`.
- [ ] 3.3 Add in-process tests for every `cli-contract` scenario:
  - `--help` and `-h`
  - `--version` matches the project version
  - `--bogus` and `frobnicate` give stderr only and exit 2
  - no arguments gives stderr usage and exit 2
  - an injected failing command gives exit 1 with a one-line stderr message and no stack trace
  - verify with `./mvnw -B test`
- [ ] 3.4 Document the exit-code table and the stdout/stderr contract in `README.md`. Verify that the documented codes match `ExitCodes`.

## 4. Diagnostic logging

- [ ] 4.1 Add `src/main/resources/logback.xml`: one stderr console appender, root level `WARN`, no file or network appenders, and redacting message and throwable converters. Verify that `--help` produces empty stderr in the in-process tests.
- [ ] 4.2 Implement the redaction rules and converters in `bootstrap.logging` (design D4). Verify with unit tests that the bearer, authorization header, DeepL key, `sk-` key and query/assignment patterns are masked, and that ordinary text such as rubric labels and file paths is left unchanged.
- [ ] 4.3 Add logging behavior tests:
  - a WARN event appears on stderr and not on stdout
  - an INFO event is suppressed by default
  - an exception message containing a DeepL key is masked in the rendered stack trace
  - no log file is created
  - verify with `./mvnw -B test`
- [ ] 4.4 Document the logging defaults and the "never log credentials; redaction is defense in depth" rule in `README.md`. Verify the README states where to find the default `logback.xml`.

## 5. Packaging and offline test foundation

- [ ] 5.1 Configure `maven-shade-plugin` 3.6.2 to produce the executable `target/repertory-translator-<version>.jar` (manifest transformer with `Main-Class` and `Implementation-Version`, a services transformer, and signature and `module-info` filters). Verify `./mvnw -B package` and `java -jar target/repertory-translator-0.1.0-SNAPSHOT.jar --help` exits 0, and review the shade overlap warnings.
- [ ] 5.2 Add `CliJarIT` (Failsafe 3.5.6), which runs the shaded JAR with `${java.home}/bin/java` in a `@TempDir` with a scrubbed environment. It covers `--help`, `--version`, `--bogus`, no arguments and "working directory remains empty". Verify with `./mvnw -B verify`, which reports the IT results.
- [ ] 5.3 Add `WireMockSmokeTest`: WireMock on `127.0.0.1` with a dynamic port, a `java.net.http.HttpClient` built with `NO_PROXY`, an asserted stubbed response, and exactly one recorded request. Verify with `./mvnw -B test -Dtest=WireMockSmokeTest`.
- [ ] 5.4 Add a "Build and run" section to `README.md`:
  - JDK 25 prerequisite, `./mvnw verify` and `java -jar target/repertory-translator-<version>.jar --help`
  - the offline-test policy
  - the cloud note about `/etc/mavenrc` and `MAVEN_SKIP_RC`
  - verify by running the documented commands as written

## 6. Continuous integration

- [ ] 6.1 Add `.github/workflows/ci.yml` (design D9):
  - triggers: `push` to `main` and `pull_request`; `permissions: contents: read`; per-ref concurrency
  - matrix: `ubuntu-latest` and `macos-latest`; Temurin 25 through SHA-pinned `actions/setup-java` v6.3.0 with the Maven cache; SHA-pinned `actions/checkout` v7.0.1
  - steps: `./mvnw -B -ntp verify` with a 20-minute timeout, and test reports uploaded only on failure through a SHA-pinned `actions/upload-artifact`
  - verify the workflow YAML parses, that every `uses:` is pinned to a 40-character SHA, and that no secret is referenced
- [ ] 6.2 Push the branch and confirm that both matrix jobs pass in GitHub Actions. Record the run URL and the per-OS result in `README.md`, listing macOS arm64 as CI-verified only after it passes and Windows as unverified.

## 7. Final verification

- [ ] 7.1 Run `./mvnw -B -ntp clean verify` locally on JDK 25 from a clean `target/`. Record the command, Maven/Java versions and test counts (unit and IT) in the change review summary.
- [ ] 7.2 Check the M0 exclusions:
  - no source adapters, migrations, SQLite, Jackson, provider code or Spring in `pom.xml` or `src/`
  - no dataset, credential or generated output files tracked (`git status`, `git ls-files`)
  - verify by inspecting the diff and running `./mvnw dependency:tree`
- [ ] 7.3 Run `openspec validate bootstrap-java-cli --strict`, then review the diff against issue #1's acceptance criteria and each spec scenario. Record any unmet item as a remaining limitation.

## Workflow follow-up

- Hand the branch to the second agent for the read-only review described in `docs/development-workflow.md`, and resolve the findings.
- After owner approval, archive the change with `openspec-archive-change`, sync the specs, run `openspec validate --all --strict` and rerun `./mvnw verify`.
- Open the pull request referencing #1 only when the owner asks. The owner merges after review and CI.
