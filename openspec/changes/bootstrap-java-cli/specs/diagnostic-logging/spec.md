# Spec Delta

## Purpose

Defines where the CLI writes diagnostic logs and how it keeps credentials out of them, so that stdout stays usable for machine-readable output and logs are safe to share.

## ADDED Requirements

### Requirement: Diagnostics on stderr
The application SHALL write all log output to stderr and never to stdout, so that stdout is reserved for command results.

#### Scenario: Log event during command execution
- **GIVEN** a command that emits a warning-level log event
- **WHEN** the command runs
- **THEN** the warning text appears on stderr
- **AND** the warning text does not appear on stdout

### Requirement: Quiet default verbosity
By default, the application SHALL suppress log events below warning level, so that successful commands produce no diagnostic noise.

#### Scenario: Informational event at default level
- **GIVEN** the default logging configuration
- **WHEN** an informational log event is emitted
- **THEN** nothing is written to stderr or stdout for that event

### Requirement: No file or remote log sinks
The default logging configuration SHALL NOT write log files or send log events to any network destination.

#### Scenario: Running a command leaves no log files
- **GIVEN** an empty working directory
- **WHEN** the user runs `repertory --bogus`
- **THEN** the working directory remains empty

### Requirement: Credential masking in log output
Before writing a log event, the application SHALL mask credential-like values, so that a credential passed into a log message by mistake is never written verbatim. Masked values include bearer tokens, authorization header values, and API-key-shaped tokens.

#### Scenario: Bearer token in a log message
- **WHEN** a log event contains `Authorization: Bearer abc123SECRETxyz`
- **THEN** the written log line does not contain `abc123SECRETxyz`
- **AND** the written log line contains a redaction marker in its place

#### Scenario: API-key-shaped token in a log message
- **WHEN** a log event contains the token `sk-proj-ABCDEFGHIJKLMNOPQRSTUV`
- **THEN** the written log line does not contain that token
- **AND** the written log line contains a redaction marker in its place

#### Scenario: Exception message containing a credential
- **WHEN** a log event includes an exception whose message contains `DeepL-Auth-Key 0123abcd-0000-0000-0000-000000000000:fx`
- **THEN** the written log output does not contain the key value
