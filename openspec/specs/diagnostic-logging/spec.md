# diagnostic-logging Specification

## Purpose

Defines where the CLI writes logs and other diagnostics, and how it keeps credentials and sensitive exception details out of them. This keeps stdout usable for machine-readable output and diagnostics safe to share.

## Requirements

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

### Requirement: Opt-in debug diagnostics
The application SHALL enable debug-level logging only when the JVM system property `repertory.log.level` is set to `DEBUG`. It SHALL NOT read credential environment variables to determine verbosity.

#### Scenario: Debug enabled by system property
- **GIVEN** the JVM is started with `-Drepertory.log.level=DEBUG`
- **WHEN** a debug-level log event is emitted
- **THEN** the event appears on stderr

### Requirement: No file or remote log sinks
The default logging configuration SHALL NOT write log files or send log events to any network destination.

#### Scenario: Running a command leaves no log files
- **GIVEN** an empty working directory
- **WHEN** the user runs `repertory --bogus`
- **THEN** the working directory remains empty

### Requirement: Credential masking in log output
Before writing a log event, the application SHALL mask credential-like values, so that a credential passed into a log message or exception by mistake is never written verbatim. Masked values include bearer tokens, authorization header values, API-key-shaped tokens and the values of secret parameters such as `password`, `token` and `api_key`. A quoted value, in double or single quotes, SHALL be masked up to its closing quote, including any spaces, scheme names or separators inside the quotes.

#### Scenario: Bearer token in a log message
- **WHEN** a log event contains `Authorization: Bearer abc123SECRETxyz`
- **THEN** the written log line does not contain `abc123SECRETxyz`
- **AND** the written log line contains a redaction marker in its place

#### Scenario: API-key-shaped token in a log message
- **WHEN** a log event contains the token `sk-proj-ABCDEFGHIJKLMNOPQRSTUV`
- **THEN** the written log line does not contain that token
- **AND** the written log line contains a redaction marker in its place

#### Scenario: Quoted authorization value in a log message
- **WHEN** a log event contains `{"Authorization": "Basic dXNlcjpwYXNz"}`
- **THEN** the written log line does not contain `dXNlcjpwYXNz`
- **AND** the written log line contains a redaction marker in its place

#### Scenario: Single-quoted secret assignment in a log message
- **WHEN** a log event contains `password='correct horse'`
- **THEN** the written log line contains neither `correct` nor `horse`
- **AND** the written log line contains a redaction marker in its place

#### Scenario: Exception message containing a credential at debug level
- **GIVEN** debug logging is enabled
- **WHEN** a log event includes an exception whose message contains `DeepL-Auth-Key 0123abcd-0000-0000-0000-000000000000:fx`
- **THEN** the written log output does not contain the key value

### Requirement: Single protected diagnostic channel
All text the CLI writes to stderr SHALL pass through the same credential masking as log events. That includes parser errors, usage shown after an error, internal-failure messages and log output. Production code SHALL NOT write to the process's standard streams or print stack traces except through this channel.

#### Scenario: Key-shaped positional argument echoed in a parser error
- **WHEN** the user runs `repertory sk-proj-ABCDEFGHIJKLMNOPQRSTUV`
- **THEN** stderr reports an unmatched argument
- **AND** stderr does not contain `sk-proj-ABCDEFGHIJKLMNOPQRSTUV`
- **AND** stderr contains a redaction marker in its place

#### Scenario: Direct standard-stream access in production code
- **GIVEN** a production class, other than the designated entry point, that writes to `System.out` or `System.err` or calls `printStackTrace`
- **WHEN** the build runs its verification
- **THEN** verification fails and names the class

### Requirement: Option values not echoed
When rejecting an option given in `--name=value` form, the CLI SHALL identify the option by name only and SHALL replace its value with a redaction marker, whatever the value looks like.

#### Scenario: Unknown option carrying a value
- **WHEN** the user runs `repertory --api-key=hunter2-not-key-shaped`
- **THEN** stderr names `--api-key` as unknown
- **AND** stderr does not contain `hunter2-not-key-shaped`
- **AND** the process exits with code 2

### Requirement: No raw exception messages in user-facing diagnostics
User-facing diagnostics for unexpected failures SHALL NOT include exception messages, causes or stack traces. Those details SHALL appear only in debug-level log output, after credential masking.

#### Scenario: Internal failure whose message contains a credential
- **GIVEN** a command that fails with an exception whose message contains `Bearer abc123SECRETxyz`
- **WHEN** that command is executed through the CLI with default logging
- **THEN** stderr does not contain `abc123SECRETxyz` or the exception message
- **AND** the process exits with code 1
