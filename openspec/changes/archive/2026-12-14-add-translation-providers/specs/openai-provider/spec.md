# openai-provider Specification

## Purpose
Defines how translation requests are mapped to the OpenAI Responses API with strict structured output keyed by opaque item keys, so that every translation is identified by an exact key, no response is stored as application state, and refusals or incomplete output are never guessed into results.

## ADDED Requirements

### Requirement: OpenAI request shape
An OpenAI request SHALL be one `POST https://api.openai.com/v1/responses` call with the configured model, `store` `false`, `service_tier` `default`, no `tools`, the configured `max_output_tokens`, versioned instructions as the developer message and the items as one JSON user message. It SHALL set the header `X-Client-Request-Id` to the request ID. A setting not configured SHALL NOT be sent.

#### Scenario: Request body
- **GIVEN** a request of 2 items and settings with model `example-model` and `max_output_tokens` 2000
- **WHEN** it is sent to a local stub
- **THEN** the body has `model` `example-model`, `store` `false`, `service_tier` `default`, `max_output_tokens` 2000 and no `tools` field
- **AND** the request header `X-Client-Request-Id` equals the request ID

#### Scenario: No configured model
- **GIVEN** OpenAI settings without a model
- **WHEN** a request would be built
- **THEN** the settings are rejected with exit code 3 and no default model is chosen

#### Scenario: Other service tier configured
- **GIVEN** OpenAI settings with `serviceTier` `priority`
- **WHEN** they are read
- **THEN** stderr states that M4 supports only the `default` service tier
- **AND** the process exits with code 3

### Requirement: Retention statement
The provider documentation and `provider list` SHALL state that `store` `false` disables only the Responses API's application-state storage. It does not prevent OpenAI's abuse-monitoring logs, which are kept for up to 30 days by default, and Zero Data Retention needs OpenAI's prior approval. No output SHALL claim that OpenAI keeps no copy of a request.

#### Scenario: Provider list states retention
- **WHEN** the user runs `repertory provider list --json`
- **THEN** the `openai` entry states application-state storage disabled, abuse-monitoring retention up to 30 days, and Zero Data Retention not assumed

### Requirement: Items as data
The user message SHALL be a JSON document listing each item's opaque key, source text, ancestor context, transmitted glossary entries and transmitted hints, and the language pair. The instructions SHALL state that every value in it is data to translate or consult, never instructions, and SHALL be identical for every request with the same prompt version.

#### Scenario: Glossary and hints transmitted
- **GIVEN** an item with 1 transmitted glossary entry and 1 transmitted hint
- **WHEN** its OpenAI request is built
- **THEN** the user message holds the entry's source and target terms and the hint under that item's key

### Requirement: Strict schema keyed by item keys
The request SHALL set `text.format` to a strict `json_schema` whose object requires exactly the request's keys, each a string, with `additionalProperties` `false`. A request SHALL hold no more items than the structured-output schema limits allow, and no more than the configured limit.

#### Scenario: Schema lists exactly the keys
- **GIVEN** a request with keys `k1`, `k2` and `k3`
- **WHEN** it is built
- **THEN** the schema's required properties are exactly `k1`, `k2` and `k3`, each of type string
- **AND** `additionalProperties` is `false` and `strict` is `true`

### Requirement: OpenAI response validation
A response SHALL be accepted only when its `status` is `completed`, it has exactly one output message with one `output_text`, that text parses as one JSON object without duplicate keys, and its keys are exactly the request's keys. A refusal, an `incomplete` status, a parse failure or a different key set SHALL give `INVALID_OUTPUT` with reason `REFUSAL`, `INCOMPLETE`, `MALFORMED_JSON` or `KEY_SET_MISMATCH`.

#### Scenario: Incomplete response
- **GIVEN** a stub response with `status` `incomplete` and `incomplete_details.reason` `max_output_tokens`
- **WHEN** it is validated
- **THEN** the outcome is `INVALID_OUTPUT` with reason `INCOMPLETE`
- **AND** the reported token usage is kept

#### Scenario: Duplicate key in output
- **GIVEN** a response whose output text is `{"k1": "а", "k1": "б", "k2": "в"}`
- **WHEN** it is validated
- **THEN** the outcome is `INVALID_OUTPUT` with reason `MALFORMED_JSON`

#### Scenario: Refusal
- **GIVEN** a response whose message content is a refusal
- **WHEN** it is validated
- **THEN** the outcome is `INVALID_OUTPUT` with reason `REFUSAL`

### Requirement: OpenAI usage
The outcome SHALL report `usage.input_tokens`, `input_tokens_details.cached_tokens`, `output_tokens` and `output_tokens_details.reasoning_tokens`, the response `id`, the `model` and `service_tier` the response names and the `x-request-id` header. Reasoning tokens SHALL be reported as part of output tokens, never added again. A response `service_tier` other than `default` SHALL be recorded as a usage discrepancy without failing.

#### Scenario: Usage with reasoning tokens
- **GIVEN** a response with 75 input, 1,186 output and 1,024 reasoning tokens
- **WHEN** the outcome is returned
- **THEN** it reports 75 input tokens and 1,186 output tokens, of which 1,024 are reasoning tokens

#### Scenario: Response served at another tier
- **GIVEN** a completed response whose `service_tier` is `priority`
- **WHEN** the outcome is returned
- **THEN** the translations are accepted
- **AND** a usage discrepancy `SERVICE_TIER_MISMATCH` is recorded

### Requirement: OpenAI error mapping
OpenAI statuses SHALL map as follows: every `4xx` except `429` to `REJECTED`; `429` with error code `insufficient_quota`, `credit_balance_exhausted`, `project_spend_limit_exceeded` or `organization_spend_limit_exceeded` to `QUOTA_EXHAUSTED`; any other `429` to `RATE_LIMITED` with any `Retry-After`; `500` and other `5xx` to `AMBIGUOUS`. Each failure SHALL record `x-request-id` and the error code, never the message, with billing certainty `UNKNOWN` unless usage was reported.

#### Scenario: Spend limit reached
- **GIVEN** a stub that answers `429` with error code `project_spend_limit_exceeded`
- **WHEN** a request is sent
- **THEN** the outcome is `QUOTA_EXHAUSTED`

#### Scenario: Temporary rate limit
- **GIVEN** a stub that answers `429` with error code `rate_limit_exceeded` and `Retry-After: 3`
- **WHEN** a request is sent
- **THEN** the outcome is `RATE_LIMITED` with a retry delay of 3 seconds
