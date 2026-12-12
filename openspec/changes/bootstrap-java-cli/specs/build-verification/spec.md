# Spec Delta

## Purpose

Guarantees that anyone, human, agent or CI, can build and verify the project reproducibly with one committed command on the supported toolchain, without network services beyond artifact downloads, datasets or credentials.

## ADDED Requirements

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
- **GIVEN** `JAVA_HOME` points to JDK 21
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

### Requirement: Offline-by-default tests
Default tests SHALL NOT need datasets, credentials, paid services or network hosts other than the loopback interface. HTTP behavior SHALL be tested only against stub servers bound to the loopback interface.

#### Scenario: HTTP stub on loopback
- **GIVEN** a stub HTTP server started by a test on a dynamic loopback port
- **WHEN** a client in the test sends a request to it, bypassing any system proxy
- **THEN** the client receives the stubbed response
- **AND** the stub server records exactly one matching request

#### Scenario: Verification without credentials
- **GIVEN** no provider credential environment variables are set
- **WHEN** the user runs `./mvnw verify`
- **THEN** all default tests pass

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
Every push to `main` and every pull request SHALL trigger CI that runs `./mvnw verify` on Java 25 on Linux x64 and macOS arm64. CI SHALL use no repository secrets and only read-only repository permissions.

#### Scenario: Pull request verification
- **WHEN** a pull request is opened or updated
- **THEN** CI runs `./mvnw verify` on Java 25 on both Linux x64 and macOS arm64
- **AND** the pull request shows a failing status if either run fails

### Requirement: Documented build evidence
The README SHALL document the commands to build, test and run the CLI, the platforms verified, and the platforms not verified.

#### Scenario: Developer reads build instructions
- **WHEN** a developer opens `README.md`
- **THEN** it lists the JDK requirement, `./mvnw verify`, the command to run the packaged JAR, and verified and unverified platforms
