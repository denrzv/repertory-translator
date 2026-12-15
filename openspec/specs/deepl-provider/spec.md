# deepl-provider Specification

## Purpose
Defines how translation requests are mapped to DeepL's text translation API and how approved glossary entries are resolved to DeepL glossaries whose content was verified, so that positional responses are mapped back by recorded order, no glossary is trusted by its name alone and nothing beyond the request's label data is sent.

## Requirements

### Requirement: DeepL request shape
A DeepL request SHALL be one `POST /v2/translate` JSON call to `https://api.deepl.com` for plan `PRO` or `https://api-free.deepl.com` for plan `FREE`, with the items' source texts in key order as `text`, the unit's source and target languages, `split_sentences` `0`, `preserve_formatting` `true`, `show_billed_characters` `true` and the configured `model_type`. It SHALL NOT set `tag_handling`, `custom_instructions` or `style_id`.

#### Scenario: Request body
- **GIVEN** a request of 2 English items for Russian with model type `quality_optimized`
- **WHEN** it is sent to a local stub
- **THEN** the body has `text` with the 2 source texts in key order, `source_lang` `EN`, `target_lang` `RU`, `split_sentences` `0` and `show_billed_characters` `true`
- **AND** the body has no `tag_handling` field

### Requirement: Shared ancestor context
Items SHALL share a DeepL request only when they have the same verbatim ancestor context and the same glossary. The ancestor texts SHALL be sent once as `context`, joined by a versioned, documented separator. A flat-path unit SHALL be sent without `context` unless "Opt-in flat-path chapter context" applies.

#### Scenario: Siblings share one request
- **GIVEN** three sibling items under the ancestors `Sleep` and `Waking`
- **WHEN** requests are built for DeepL
- **THEN** one request carries all three texts and one `context` built from `Sleep` and `Waking`

#### Scenario: Different contexts are split
- **GIVEN** two items with different ancestor contexts
- **WHEN** requests are built for DeepL
- **THEN** they are in different requests

### Requirement: Opt-in flat-path chapter context
The DeepL setting `flatPathContext` SHALL default to `false`. When `false` it SHALL be left out of the canonical settings, so fingerprints and payload digests stay unchanged. When `true`, flat-path items SHALL share a request only when their verbatim first top-level segment is also equal. They SHALL carry as `context` the fixed descriptive text of rule `deepl-flat-context-v1` naming that segment as the chapter, written as document content rather than as instructions.

#### Scenario: Flat paths without the setting
- **GIVEN** flat-path items `Sleep, deep` and `Vertigo, morning` and settings without `flatPathContext`
- **WHEN** requests are built for DeepL
- **THEN** the request bodies carry no `context`, and the settings fingerprint and payload digests equal those built before this change

#### Scenario: Flat-path chapter context
- **GIVEN** `deepl.flatPathContext` `true` and flat-path items `Sleep, deep`, `Sleep, chill, during` and `Vertigo, morning`
- **WHEN** requests are built for DeepL
- **THEN** the two `Sleep` items share one request whose `context` is the `deepl-flat-context-v1` text naming chapter `Sleep`, and `Vertigo, morning` is in another request naming chapter `Vertigo`
- **AND** the settings fingerprint differs from the one with the setting `false`

### Requirement: DeepL limits
A DeepL request SHALL contain at most 50 texts and its JSON body SHALL be at most 128 KiB, or the lower configured limits. The request builder SHALL reserve a fixed allowance for a `glossary_id` field in every request whose items need a glossary. After glossary resolution, the final serialized body including `glossary_id` SHALL be checked again; a request over either limit SHALL NOT be sent and SHALL give `NOT_SENT` with reason `REQUEST_TOO_LARGE`, never a truncated request.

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
The outcome SHALL report the response's `billed_characters` as the billed characters and each `model_type_used`, also when a translation's text fails validation. Context characters SHALL NOT be counted as billed. When `billed_characters` differs from the code points of the request's texts, the outcome SHALL record a usage discrepancy without failing.

#### Scenario: Billed characters reported
- **GIVEN** a response with `billed_characters` 46 for texts of 46 code points and a context of 30 code points
- **WHEN** the outcome is returned
- **THEN** its billed characters are 46 and no discrepancy is recorded

#### Scenario: Usage kept when a translation field is invalid
- **GIVEN** a response `{"translations":[{"text":null,"billed_characters":5}]}`
- **WHEN** the outcome is returned
- **THEN** it is `INVALID_OUTPUT` with reason `MALFORMED_RESPONSE`
- **AND** its billed characters are 5 with billing certainty `USAGE_REPORTED`

#### Scenario: Final body over the limit after glossary resolution
- **GIVEN** a request whose body is within the limit without `glossary_id` and a configured `maxRequestBytes` that the final body with `glossary_id` exceeds
- **WHEN** it is prepared after glossary resolution
- **THEN** no HTTP request is made
- **AND** the outcome is `NOT_SENT` with reason `REQUEST_TOO_LARGE`

### Requirement: DeepL error mapping
DeepL translation statuses SHALL map as follows: `400`, `403`, `404` and `413` to `REJECTED`; `429` and `529` to `RATE_LIMITED` with any `Retry-After`; `456` to `QUOTA_EXHAUSTED`; `500`, `503`, `504` and other `5xx` to `AMBIGUOUS`. Each failure SHALL record the `X-Trace-ID` response header when present and SHALL have billing certainty `UNKNOWN`.

#### Scenario: Quota exhausted
- **GIVEN** a stub that answers `456`
- **WHEN** a request is sent
- **THEN** the outcome is `QUOTA_EXHAUSTED`
- **AND** the trace ID from `X-Trace-ID` is recorded

### Requirement: Glossary entry sets
The entry set of a request SHALL be its transmitted glossary entries that are still approved, as source-to-target pairs sorted by source term. Its content digest (`deepl-glossary-v2`) SHALL be SHA-256 over the source language, the target language and the canonical TSV of the set. The derived glossary name SHALL be `repertory-` plus the first 32 hex digits of that digest. The name is a lookup hint only and SHALL NOT be treated as proof of content.

#### Scenario: Equal entry sets
- **GIVEN** two requests whose items transmit the same approved entries in different orders
- **WHEN** their entry sets are computed
- **THEN** both have the same canonical TSV, content digest and derived name

### Requirement: Glossary entries DeepL cannot hold
An entry set that DeepL cannot represent SHALL NOT be uploaded. An entry is invalid (`INVALID_TERM`) when its source or target is empty, has leading or trailing whitespace, contains a control character or a Unicode line or paragraph separator, or exceeds 1,024 UTF-8 bytes. A set is invalid when one source term appears twice (`DUPLICATE_SOURCE_TERM`). Items with such a set SHALL be sent without `glossary_id` and SHALL record `GLOSSARY_NOT_APPLIED` with the cause.

#### Scenario: Conflicting source terms
- **GIVEN** two transmitted entries `stitching pain` → `колющая боль` and `stitching pain` → `колотье`
- **WHEN** a DeepL request is prepared
- **THEN** no glossary is looked up or created and the request has no `glossary_id`
- **AND** its items record `GLOSSARY_NOT_APPLIED` with cause `DUPLICATE_SOURCE_TERM`

#### Scenario: Term with trailing whitespace
- **GIVEN** a transmitted entry whose source term is `burning ` with a trailing space
- **WHEN** a DeepL request is prepared
- **THEN** the request has no `glossary_id`
- **AND** its items record `GLOSSARY_NOT_APPLIED` with cause `INVALID_TERM`

### Requirement: Glossary set size and language pair
An entry set whose TSV exceeds the 10 MiB glossary limit SHALL give cause `GLOSSARY_TOO_LARGE`, and a language pair outside the adapter's pinned glossary pairs SHALL give cause `LANGUAGE_PAIR_UNSUPPORTED`. Their items SHALL be sent without `glossary_id` and SHALL record `GLOSSARY_NOT_APPLIED` with the cause. No external call SHALL be made to discover supported pairs.

#### Scenario: Unsupported pair
- **GIVEN** a request whose language pair is not in the pinned glossary pairs
- **WHEN** a DeepL request is prepared
- **THEN** no glossary call is made and the request has no `glossary_id`
- **AND** its items record `GLOSSARY_NOT_APPLIED` with cause `LANGUAGE_PAIR_UNSUPPORTED`

### Requirement: Glossary candidate lookup
Glossary resolution SHALL list glossaries under a `GLOSSARY_LOOKUP` permit and select as candidates the glossaries whose name equals the derived name and that have exactly one dictionary, for the request's language pair. More candidates than the configured maximum SHALL be refused with reason `GLOSSARY_CONFLICT` without retrieving any entries.

#### Scenario: Several matching names
- **GIVEN** more candidates with the derived name than the configured maximum
- **WHEN** the glossary is resolved
- **THEN** no entries are retrieved and nothing is created
- **AND** the resolution is refused with reason `GLOSSARY_CONFLICT`

### Requirement: Content-verified glossary reuse
For each candidate, resolution SHALL retrieve the dictionary's entries under a separate `GLOSSARY_ENTRIES` permit, parse the returned TSV and compare the pairs exactly, without trimming or case folding, with the request's entry set. It SHALL reuse a glossary only when exactly one candidate's content is equal; otherwise it SHALL refuse with `GLOSSARY_CONFLICT`. Name, entry count and creation time SHALL NOT count as evidence of equal content.

#### Scenario: Existing glossary reused after content check
- **GIVEN** a DeepL stub that lists one glossary with the derived name whose retrieved entries equal the request's entry set
- **WHEN** the glossary is resolved
- **THEN** no glossary is created
- **AND** the request carries that glossary's `glossary_id`
- **AND** the stub records one lookup and one entry retrieval, each under its own permit

#### Scenario: Same name and count, different content
- **GIVEN** a stub glossary with the derived name and the same entry count whose retrieved entries differ in one target term
- **WHEN** the glossary is resolved
- **THEN** it is not reused and nothing is created
- **AND** the resolution is refused with reason `GLOSSARY_CONFLICT`

### Requirement: Separately authorized glossary creation
When no glossary has the derived name, resolution SHALL create one with `POST /v3/glossaries`, one dictionary with `entries_format` `tsv`, only under a `GLOSSARY_CREATE` permit whose opt-in names that operation and whose payload digest covers the exact creation body. A lookup permit SHALL NOT authorize creation. After a `201` response, the returned dictionary's source language, target language and entry count SHALL match the request before the glossary ID is used.

#### Scenario: Glossary creation needs its own permit
- **GIVEN** a lookup that found no glossary and no `GLOSSARY_CREATE` permit
- **WHEN** a glossary would be created
- **THEN** nothing is sent
- **AND** resolution is refused by the gate with reason `NO_OPT_IN` or `NO_PERMIT`

#### Scenario: Glossary created under its permit
- **GIVEN** a lookup that found no glossary and a `GLOSSARY_CREATE` permit for the entry set
- **WHEN** the glossary is resolved
- **THEN** the stub records exactly one creation request whose body is the permitted body
- **AND** the request carries the returned `glossary_id`

### Requirement: Ambiguous glossary creation
A creation that times out, loses its connection after sending, receives a `5xx` or receives a successful status with an invalid body SHALL give `AMBIGUOUS` with reason `GLOSSARY_CREATE_UNCERTAIN`; a `201` whose pair or entry count does not match SHALL give `GLOSSARY_MISMATCH`. Its items SHALL NOT be sent with or without a glossary until a later lookup, under new permits, finds the glossary and verifies its content; that decision belongs to M5.

#### Scenario: Creation times out
- **GIVEN** a stub that receives the creation request and does not answer within the deadline
- **WHEN** the glossary is resolved
- **THEN** the outcome is `AMBIGUOUS` with reason `GLOSSARY_CREATE_UNCERTAIN`
- **AND** the stub records exactly one creation request
- **AND** no translation request for its items is sent

#### Scenario: Invalid successful creation response
- **GIVEN** a stub that answers a creation request with `201` and a body without a glossary ID
- **WHEN** the glossary is resolved twice in the same process with no glossary listed
- **THEN** the first outcome is `AMBIGUOUS` with reason `GLOSSARY_CREATE_UNCERTAIN`
- **AND** the second resolution is refused with reason `GLOSSARY_CREATE_UNRESOLVED`
- **AND** the stub records exactly one creation request

### Requirement: No glossary recreation in the same process
After any transmitted creation that was not definitively refused (refused before sending, `4xx`, rate limit or glossary limit), including a confirmed one, resolution SHALL NOT create the same glossary again in the same process and SHALL refuse a later creation with `GLOSSARY_CREATE_UNRESOLVED`. A later lookup that finds exactly one content-equal glossary MAY still reuse it.

#### Scenario: No blind recreation
- **GIVEN** a creation that ended `AMBIGUOUS` and a later lookup in the same process that finds no glossary with the derived name
- **WHEN** resolution runs again
- **THEN** no creation request is sent
- **AND** the resolution is refused with reason `GLOSSARY_CREATE_UNRESOLVED`

#### Scenario: Mismatching created glossary not recreated
- **GIVEN** a stub that answers a creation request with `201` and an entry count different from the entry set
- **WHEN** the glossary is resolved twice in the same process with no glossary listed
- **THEN** the first resolution gives `GLOSSARY_MISMATCH` and the second `GLOSSARY_CREATE_UNRESOLVED`
- **AND** the stub records exactly one creation request

#### Scenario: Creation refused by the provider may be attempted again
- **GIVEN** a creation that the provider answered with `400`
- **WHEN** the glossary is resolved again and the provider now answers `201` with a matching glossary
- **THEN** the glossary is verified
- **AND** the stub records two creation requests

### Requirement: Serialized glossary resolution
Resolutions of the same glossary entry set (the same derived name) SHALL be serialized within the process from the lookup through any creation, so concurrent resolutions never create the same glossary content twice. A lookup permit that expired while waiting SHALL be replaced by a new permit before anything is sent. Persistent reconciliation across processes belongs to M5.

#### Scenario: Concurrent resolutions
- **GIVEN** 8 threads resolving the same entry set at the same time, and a stub that lists the glossary only after it was created
- **WHEN** all of them resolve
- **THEN** the stub records exactly one creation request
- **AND** every resolution gives the same verified glossary

### Requirement: DeepL glossary error mapping
Glossary statuses SHALL map like translation statuses, except that `456` SHALL map to `QUOTA_EXHAUSTED` with reason `GLOSSARY_LIMIT`, because DeepL documents it there as a glossary request or count limit. Every glossary failure SHALL record `X-Trace-ID` and have billing certainty `UNKNOWN`.

#### Scenario: Glossary limit on creation
- **GIVEN** a stub that answers `456` to a creation request
- **WHEN** the glossary is resolved
- **THEN** the outcome is `QUOTA_EXHAUSTED` with reason `GLOSSARY_LIMIT`
- **AND** no translation request for its items is sent

### Requirement: Offline glossary preview
An offline preview SHALL describe each glossary a run would need by language pair, entry count, content digest and derived name, with status `UNRESOLVED`. It SHALL NOT look up, retrieve or create a glossary and SHALL NOT report a glossary ID. Request sizes SHALL include the reserved `glossary_id` allowance.

#### Scenario: Preview of a request with glossary entries
- **GIVEN** a stored permitted synthetic plan whose DeepL request transmits 2 approved entries
- **WHEN** the user runs `repertory provider preview --plan 1 --provider deepl --json`
- **THEN** the report lists one required glossary with 2 entries, its content digest, derived name and status `UNRESOLVED`, and no glossary ID
- **AND** no connection is opened

#### Scenario: Preview size includes the glossary allowance
- **GIVEN** a stored permitted synthetic plan whose DeepL request needs a glossary
- **WHEN** the user previews it with `--show-payload`
- **THEN** the payload contains no `glossary_id`
- **AND** the reported request size is the payload size plus the reserved `glossary_id` allowance

### Requirement: Hints are not sent to DeepL
DeepL offers no channel for translation hints. Transmitted hints SHALL NOT be sent to DeepL, and each affected item SHALL record reason `HINTS_NOT_SUPPORTED` with the number of hints not sent.

#### Scenario: Item with hints
- **GIVEN** an item with 2 transmitted hints
- **WHEN** its DeepL request is built
- **THEN** neither hint appears in the request
- **AND** the item records `HINTS_NOT_SUPPORTED` with 2 hints
