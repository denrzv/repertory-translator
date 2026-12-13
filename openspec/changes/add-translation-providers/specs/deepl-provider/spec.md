# deepl-provider Specification

## Purpose
Defines how translation requests are mapped to DeepL's text translation API and how approved glossary entries become DeepL glossaries, so that positional responses are mapped back by recorded order and nothing beyond the request's label data is sent.

## ADDED Requirements

### Requirement: DeepL request shape
A DeepL request SHALL be one `POST /v2/translate` JSON call to the configured Pro or Free base URL, with the items' source texts in key order as `text`, the unit's source and target languages, `split_sentences` `0`, `preserve_formatting` `true`, `show_billed_characters` `true` and the configured `model_type`. It SHALL NOT set `tag_handling`, `custom_instructions` or `style_id`.

#### Scenario: Request body
- **GIVEN** a request of 2 English items for Russian with model type `quality_optimized`
- **WHEN** it is sent to a local stub
- **THEN** the body has `text` with the 2 source texts in key order, `source_lang` `EN`, `target_lang` `RU`, `split_sentences` `0` and `show_billed_characters` `true`
- **AND** the body has no `tag_handling` field

### Requirement: Shared ancestor context
Items SHALL share a DeepL request only when they have the same verbatim ancestor context and the same glossary. The ancestor texts SHALL be sent once as `context`, joined by a versioned, documented separator. A flat-path unit SHALL be sent without `context`.

#### Scenario: Siblings share one request
- **GIVEN** three sibling items under the ancestors `Sleep` and `Waking`
- **WHEN** requests are built for DeepL
- **THEN** one request carries all three texts and one `context` built from `Sleep` and `Waking`

#### Scenario: Different contexts are split
- **GIVEN** two items with different ancestor contexts
- **WHEN** requests are built for DeepL
- **THEN** they are in different requests

### Requirement: DeepL limits
A DeepL request SHALL contain at most 50 texts and its JSON body SHALL be at most 128 KiB, or the lower configured limits. A request SHALL NOT be sent when it exceeds either limit.

#### Scenario: 51 siblings
- **GIVEN** 51 sibling items with the same context and glossary
- **WHEN** requests are built for DeepL
- **THEN** two requests are built, with 50 and 1 texts, in plan order

### Requirement: Positional mapping by recorded order
The `translations` array SHALL be mapped to items by position in the recorded key order. The response SHALL have exactly as many translations as the request has texts; otherwise the outcome SHALL be `INVALID_OUTPUT` with reason `CARDINALITY_MISMATCH`. A `detected_source_language` that differs from the requested source language SHALL be recorded as a warning on that item.

#### Scenario: Extra translation
- **GIVEN** a request of 2 texts and a response with 3 translations
- **WHEN** the response is validated
- **THEN** the outcome is `INVALID_OUTPUT` with reason `CARDINALITY_MISMATCH`

### Requirement: DeepL usage
The outcome SHALL report the response's `billed_characters` as the billed characters and each `model_type_used`. Context characters SHALL NOT be counted as billed. When `billed_characters` differs from the code points of the request's texts, the outcome SHALL record a usage discrepancy without failing.

#### Scenario: Billed characters reported
- **GIVEN** a response with `billed_characters` 46 for texts of 46 code points and a context of 30 code points
- **WHEN** the outcome is returned
- **THEN** its billed characters are 46 and no discrepancy is recorded

### Requirement: DeepL error mapping
DeepL statuses SHALL map as follows: `400`, `403`, `404` and `413` to `REJECTED`; `429` and `529` to `RATE_LIMITED` with any `Retry-After`; `456` to `QUOTA_EXHAUSTED`; `500`, `503`, `504` and other `5xx` to `AMBIGUOUS`. Each failure SHALL record the `X-Trace-ID` response header when present.

#### Scenario: Quota exhausted
- **GIVEN** a stub that answers `456`
- **WHEN** a request is sent
- **THEN** the outcome is `QUOTA_EXHAUSTED`
- **AND** the trace ID from `X-Trace-ID` is recorded

### Requirement: Content-addressed DeepL glossaries
A request with transmitted glossary entries SHALL reference a DeepL v3 glossary whose name is derived from the digest of the language pair and the entries, so equal entry sets reuse one glossary. A glossary SHALL be created only through the dispatch gate and only from entries that are still approved at dispatch time.

#### Scenario: Existing glossary reused
- **GIVEN** a DeepL stub that lists a ready glossary with the derived name and matching entry count
- **WHEN** a request with that entry set is prepared
- **THEN** no glossary is created
- **AND** the request carries that glossary's `glossary_id`

#### Scenario: Glossary creation needs a permit
- **GIVEN** no dispatch permit for the glossary's entries
- **WHEN** a glossary would be created
- **THEN** nothing is sent and the outcome is refused by the gate

### Requirement: Glossary entries DeepL cannot hold
An entry set that DeepL cannot represent SHALL NOT be uploaded: a term containing a tab or line break, an empty term, or two entries with the same source term and different targets. Items with such a set SHALL be sent without `glossary_id`, and each SHALL record reason `GLOSSARY_NOT_APPLIED` with the cause.

#### Scenario: Conflicting source terms
- **GIVEN** two transmitted entries `stitching pain` → `колющая боль` and `stitching pain` → `колотье`
- **WHEN** a DeepL request is prepared
- **THEN** no glossary is created and the request has no `glossary_id`
- **AND** its items record `GLOSSARY_NOT_APPLIED` with cause `DUPLICATE_SOURCE_TERM`

### Requirement: Hints are not sent to DeepL
DeepL offers no channel for translation hints. Transmitted hints SHALL NOT be sent to DeepL, and each affected item SHALL record reason `HINTS_NOT_SUPPORTED` with the number of hints not sent.

#### Scenario: Item with hints
- **GIVEN** an item with 2 transmitted hints
- **WHEN** its DeepL request is built
- **THEN** neither hint appears in the request
- **AND** the item records `HINTS_NOT_SUPPORTED` with 2 hints
