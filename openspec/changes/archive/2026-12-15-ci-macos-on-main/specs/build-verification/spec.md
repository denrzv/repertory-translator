# Spec Delta

## MODIFIED Requirements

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
