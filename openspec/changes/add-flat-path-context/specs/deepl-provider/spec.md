# Spec Delta

## MODIFIED Requirements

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

## ADDED Requirements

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
