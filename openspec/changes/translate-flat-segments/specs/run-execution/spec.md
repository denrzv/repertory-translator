# Spec Delta

## ADDED Requirements

### Requirement: Optional request pacing
The provider setting `dispatch.minIntervalMillis` SHALL accept 0 to 60000, default 0, and be left out of the canonical settings when 0. When positive, `run start` and `run resume` SHALL begin each external provider transmission at least that long after the previous transmission in the same process completed. The wait SHALL happen outside any SQLite transaction and before a permit is issued. Pacing SHALL NOT retry, resend or change any request.

#### Scenario: Paced dispatch
- **GIVEN** settings with `dispatch.minIntervalMillis` 1000 and a plan with three DeepL requests
- **WHEN** the run executes against localhost WireMock with a controllable clock
- **THEN** each request is sent at least 1000 ms after the previous response was received, regardless of how long send-time revalidation took, and each is sent exactly once

#### Scenario: Default unchanged
- **GIVEN** settings without `dispatch.minIntervalMillis`
- **WHEN** the settings fingerprint is computed and a run executes
- **THEN** the fingerprint equals the one before this change and no wait occurs
