# architecture-boundaries Specification

## Purpose

Keeps the single-module modular monolith on its ports-and-adapters structure. Dependency-direction and network-isolation rules are checked on every build, so violations fail verification instead of drifting in unnoticed.

## Requirements

### Requirement: Complete production analysis
Architecture verification SHALL analyze every class in the compiled production output, whatever its package, and SHALL fail when the analyzed set is empty or does not contain the CLI entry point. A class outside the expected packages is then never silently skipped.

#### Scenario: Analysis covers the whole production output
- **WHEN** the build runs its architecture verification
- **THEN** the analyzed classes include every class compiled from production sources
- **AND** they include the CLI entry point

#### Scenario: Misconfigured analysis input
- **GIVEN** the architecture verification is pointed at an empty or wrong class location
- **WHEN** the build runs its verification
- **THEN** verification fails instead of passing with zero analyzed classes

### Requirement: Layered package structure
Every production class SHALL reside in one of these layers under `com.github.denrzv.repertorytranslator`, as described in `docs/architecture.md`:
- `domain`
- `application`
- `adapter.in`
- `adapter.out`
- `bootstrap`

Classes directly in the base package or outside it are misplaced.

#### Scenario: Class outside the base package
- **GIVEN** a production class in a package outside `com.github.denrzv.repertorytranslator`
- **WHEN** the build runs its verification
- **THEN** verification fails and names the misplaced class

#### Scenario: Class in the base package but outside any layer
- **GIVEN** a production class directly in `com.github.denrzv.repertorytranslator` or in an unknown sub-package
- **WHEN** the build runs its verification
- **THEN** verification fails and names the misplaced class

### Requirement: Inward dependency direction
Dependencies SHALL point inward only:
- `domain` depends on no other layer.
- `application` depends only on `domain`.
- Adapters depend only on `application` and `domain`.
- Only `bootstrap` may depend on every layer, because it wires them together.

Adapters SHALL NOT depend on other adapters; in particular, an inbound adapter SHALL NOT depend on an outbound adapter.

#### Scenario: Domain referencing an adapter
- **GIVEN** a domain class that references a class in an adapter package
- **WHEN** the build runs its verification
- **THEN** verification fails and reports the violating dependency

#### Scenario: Inbound adapter referencing an outbound adapter
- **GIVEN** a class in an inbound adapter that references a class in an outbound adapter
- **WHEN** the build runs its verification
- **THEN** verification fails and reports the violating dependency

### Requirement: Independent adapters
Each sub-package of `adapter.in` and each sub-package of `adapter.out` is a distinct adapter. Distinct inbound adapters SHALL NOT depend on each other, and distinct outbound adapters SHALL NOT depend on each other.

#### Scenario: Inbound adapter referencing another inbound adapter
- **GIVEN** a class in one inbound adapter package that references a class in a different inbound adapter package
- **WHEN** the build runs its verification
- **THEN** verification fails and reports the violating dependency

#### Scenario: Outbound adapter referencing another outbound adapter
- **GIVEN** a class in one outbound adapter package that references a class in a different outbound adapter package
- **WHEN** the build runs its verification
- **THEN** verification fails and reports the violating dependency

### Requirement: Framework-free domain
Domain classes SHALL depend only on the Java standard library (excluding networking, SQL and desktop APIs). They SHALL NOT depend on CLI, logging, persistence, HTTP or serialization libraries.

#### Scenario: Domain referencing the CLI library
- **GIVEN** a domain class that references a command-line parsing library type
- **WHEN** the build runs its verification
- **THEN** verification fails and reports the violating dependency

### Requirement: Network clients confined to outbound adapters
Only classes in outbound adapter packages SHALL use network client APIs, such as HTTP clients, URL connections and sockets. This makes it structurally visible where external requests can originate.

#### Scenario: Application code opening an HTTP connection
- **GIVEN** an application-layer class that uses an HTTP client API
- **WHEN** the build runs its verification
- **THEN** verification fails and reports the violating class

### Requirement: Excluded frameworks
Production code SHALL NOT depend on dependency-injection containers, application frameworks or embedded servers that no accepted ADR approves.

#### Scenario: Production dependency on an excluded framework
- **GIVEN** a production-scope dependency on a Spring artifact or an embedded server artifact
- **WHEN** the build runs its verification
- **THEN** verification fails and names the banned dependency

### Requirement: Rules proven non-vacuous
Each architecture rule, including package placement, SHALL be accompanied by a check showing that it fails on a deliberately violating example. A rule that cannot detect violations then does not pass silently.

#### Scenario: Violating fixture is detected
- **GIVEN** a test-only fixture that breaks a rule
- **WHEN** that rule is evaluated against the fixture
- **THEN** the evaluation reports at least one violation

#### Scenario: Misplaced fixture is detected
- **GIVEN** a test-only fixture class in a package outside `com.github.denrzv.repertorytranslator`
- **WHEN** the package-placement rule is evaluated against it
- **THEN** the evaluation reports that class as misplaced
