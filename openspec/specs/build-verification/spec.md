# build-verification Specification

## Purpose

Guarantees that anyone, human, agent or CI, can build and verify the project reproducibly with one committed command on the supported toolchain, without datasets or credentials. Network isolation is proven where the platform supports it.

## Requirements

### Requirement: Single verification command
The repository SHALL provide a committed Maven Wrapper so that `./mvnw verify`, run from the repository root, compiles the project, runs all default tests, packages the executable and applies all build checks. No separately installed Maven is needed.

#### Scenario: Fresh clone verification
- **GIVEN** a fresh clone and an installed JDK 25
- **WHEN** the user runs `./mvnw verify`
- **THEN** the build completes successfully
- **AND** the wrapper uses the Maven version pinned in the repository

### Requirement: Integrity-checked build tool download
The wrapper SHALL pin the Maven distribution version and verify its checksum before use. It SHALL NOT require a binary wrapper JAR committed to the repository.

#### Scenario: Tampered distribution
- **GIVEN** a Maven distribution whose checksum does not match the pinned value
- **WHEN** the wrapper attempts to use it
- **THEN** the wrapper aborts with an error instead of running the build

### Requirement: Java 25 toolchain enforcement
The build SHALL compile for Java release 25 and SHALL fail early with a clear message when run on a JDK older than 25.

#### Scenario: Build on an older JDK
- **GIVEN** Maven runs on a JDK older than 25
- **WHEN** the user runs `./mvnw verify`
- **THEN** the build fails before compiling
- **AND** the failure message states that Java 25 or newer is required

### Requirement: Pinned and convergent dependencies
All build plugins and dependencies SHALL have explicit versions. The build SHALL fail when transitive dependencies resolve to conflicting versions of the same artifact.

#### Scenario: Divergent transitive versions
- **GIVEN** two dependencies that require different versions of the same artifact
- **WHEN** the build runs its verification
- **THEN** the build fails and names the divergent artifact

### Requirement: Warnings treated as errors
Compilation of production and test code SHALL treat compiler lint warnings as errors.

#### Scenario: Code introducing a lint warning
- **GIVEN** a source change that triggers a compiler lint warning
- **WHEN** the project is compiled
- **THEN** compilation fails

### Requirement: Credential-free verification
Default tests SHALL pass without datasets, provider credentials or paid services on every supported platform. Tests that launch the CLI SHALL run it with an environment stripped of provider credential variables.

#### Scenario: Verification without credentials
- **GIVEN** no provider credential environment variables are set
- **WHEN** the user runs `./mvnw verify`
- **THEN** all default tests pass

### Requirement: Loopback-only HTTP tests
Default tests SHALL exercise HTTP behavior only against stub servers bound to the loopback interface, with clients that bypass any configured system proxy.

#### Scenario: HTTP stub on loopback
- **GIVEN** a stub HTTP server started by a test on a dynamic loopback port
- **WHEN** a client in the test sends a request to it, bypassing any system proxy
- **THEN** the client receives the stubbed response
- **AND** the stub server records exactly one matching request

### Requirement: Network-isolated verification on Linux CI
CI SHALL re-run the full offline verification on Linux inside a network namespace that has only a loopback interface. It SHALL first assert that an external host cannot be reached, so the check cannot pass vacuously. A test that needs external network access then fails the build.

#### Scenario: Isolation is effective
- **GIVEN** the Linux CI job has created the isolated network namespace
- **WHEN** the isolation preflight attempts to reach an external host
- **THEN** the attempt fails
- **AND** the job continues to the isolated verification only after that failure

#### Scenario: Offline verification inside isolation
- **GIVEN** build dependencies were resolved by an earlier, non-isolated step
- **WHEN** `./mvnw -o verify` runs inside the isolated namespace
- **THEN** all default tests, including loopback HTTP tests and packaged-JAR tests, pass

### Requirement: Documented isolation limitations
The project SHALL document that network isolation is enforced only in the Linux CI job. On macOS, on Windows and in local developer runs, verification is credential-free but not network-isolated.

#### Scenario: Developer reads the verification guarantees
- **WHEN** a developer reads the build documentation
- **THEN** it distinguishes credential-free verification from network-isolated verification
- **AND** it lists the platforms where isolation is not enforced

### Requirement: Executable artifact
Packaging SHALL produce a single self-contained executable JAR that runs the CLI with `java -jar` on an installed JDK 25. The packaged JAR SHALL be verified against the CLI contract during `./mvnw verify`.

#### Scenario: Packaged JAR help
- **GIVEN** the project has been packaged
- **WHEN** `java -jar` runs the produced JAR with `--help`
- **THEN** usage text is written to stdout
- **AND** the process exits with code 0

#### Scenario: Packaged JAR unknown option
- **GIVEN** the project has been packaged
- **WHEN** `java -jar` runs the produced JAR with `--bogus`
- **THEN** a diagnostic is written to stderr
- **AND** the process exits with code 2

### Requirement: Continuous integration on supported platforms
CI SHALL run `./mvnw verify` on Java 25 on Linux x64 for every pull request, including draft pull requests, and on Linux x64 and macOS arm64 for every push to `main` and every manual run. CI SHALL use no repository secrets and only read-only repository permissions.

#### Scenario: Draft pull request verification
- **WHEN** a draft pull request is opened or updated
- **THEN** CI runs `./mvnw verify` on Java 25 on Linux x64 and no macOS job
- **AND** CI runs the network-isolated verification on Linux
- **AND** the pull request shows a failing status if any run fails

#### Scenario: Main and manual verification
- **WHEN** a commit is pushed to `main`, or CI is started manually
- **THEN** CI runs `./mvnw verify` on Java 25 on both Linux x64 and macOS arm64
- **AND** CI runs the network-isolated verification on Linux

### Requirement: Documented build commands
The README SHALL document the JDK requirement, the commands to build, test and run the CLI, and the platforms covered by CI and those not covered.

#### Scenario: Developer reads build instructions
- **WHEN** a developer opens `README.md`
- **THEN** it lists the JDK requirement, `./mvnw verify`, the command to run the packaged JAR, and covered and uncovered platforms

### Requirement: Secret scanning in CI
A dedicated CI workflow SHALL scan the repository for secrets with Gitleaks on every push and every pull request, including draft pull requests. It SHALL fetch and scan the full Git history reachable from the checked-out commit, and SHALL fail when a leak is detected.

#### Scenario: Leak in a pushed commit
- **GIVEN** a commit that adds a credential matching a default Gitleaks rule
- **WHEN** the commit is pushed or included in a pull request
- **THEN** the secret-scan workflow fails
- **AND** the pull request shows a failing status

#### Scenario: Secret removed in a later commit
- **GIVEN** a credential that was committed and deleted in a later commit
- **WHEN** the secret-scan workflow scans the branch
- **THEN** the credential is still reported, because the full history is scanned

### Requirement: Pinned and least-privilege secret-scan workflow
The secret-scan workflow SHALL pin every GitHub Action to an immutable commit SHA and pin the Gitleaks version, verifying the downloaded binary against a pinned SHA-256. It SHALL use only read-only repository permissions and no repository secrets or license keys.

#### Scenario: Tampered scanner download
- **GIVEN** a Gitleaks archive whose SHA-256 does not match the pinned value
- **WHEN** the workflow installs Gitleaks
- **THEN** the job fails before scanning

### Requirement: Redacted secret-scan output
Every Gitleaks invocation in CI, in the pre-commit hook and in the self-test SHALL redact secret values completely. No secret value SHALL appear in console output or reports.

#### Scenario: Finding is reported without its value
- **WHEN** a scan reports a finding
- **THEN** the output names the rule, file, line and commit
- **AND** the secret value is shown as `REDACTED`

### Requirement: Default rules and narrowly scoped exceptions
The Gitleaks configuration SHALL extend the default rule set and SHALL NOT disable default rules. It SHALL NOT exclude whole directories; test sources and OpenSpec artifacts SHALL be scanned. Synthetic test credentials that match a rule SHALL be exempted only by an inline `gitleaks:allow` annotation on the single line, or by a documented allowlist entry that requires both one exact file path and the exact value. Each exception SHALL state that the value is synthetic.

#### Scenario: Synthetic credential with a line exception
- **GIVEN** a test line holding a synthetic, format-valid credential annotated with `gitleaks:allow`
- **WHEN** the repository is scanned
- **THEN** that line produces no finding
- **AND** an unannotated line with the same value is still reported

#### Scenario: File-and-value allowlist entry
- **GIVEN** an allowlist entry for one exact synthetic value in one exact file
- **WHEN** the same value appears in another file, or another credential appears in that file
- **THEN** those occurrences are reported

#### Scenario: Secret in a test or OpenSpec file
- **GIVEN** a credential without an exception in `src/test` or `openspec`
- **WHEN** the repository is scanned
- **THEN** the credential is reported

### Requirement: Verified secret detection
The repository SHALL provide a self-test that verifies detection with synthetic secrets in temporary Git repositories, without writing secrets to the working repository or containing literal secrets itself. CI SHALL run the self-test before the scan, so the scan cannot pass vacuously.

#### Scenario: Self-test in CI
- **WHEN** the secret-scan workflow runs
- **THEN** the self-test confirms that the configured scanner detects synthetic secrets in committed history and in staged changes, that output is redacted, and that exceptions apply only where scoped
- **AND** the workflow fails if any of these checks fails

### Requirement: Local pre-commit secret scanning
The repository SHALL provide a pre-commit configuration that runs Gitleaks on staged changes, with redaction, at a version pinned to an immutable commit and equal to the CI version.

#### Scenario: Staged secret blocked locally
- **GIVEN** a developer installed the pre-commit hook
- **WHEN** they commit a staged change that contains a credential matching a default rule
- **THEN** the commit is rejected
- **AND** the output shows the finding without the secret value

### Requirement: Documented secret scanning
The README SHALL document how to install and run Gitleaks and the pre-commit hook, how to run the self-test, the redaction behavior and the exception policy for synthetic credentials. The agent instructions SHALL state the secret-scanning requirements.

#### Scenario: Developer reads the secret-scanning documentation
- **WHEN** a developer opens `README.md`
- **THEN** it lists the pinned Gitleaks version, the installation and scan commands, the pre-commit setup and the exception policy
