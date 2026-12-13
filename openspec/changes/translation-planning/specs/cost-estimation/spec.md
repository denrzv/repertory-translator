# Spec Delta

## Purpose

Estimates, offline and before any provider exists, the volume and cost a plan would incur: code points, context, requests, tokens, and bounded verification and repair. It uses only explicit, dated prices and stated assumptions, and reports every unknown component as unknown rather than zero.

## ADDED Requirements

### Requirement: Volume estimates without a profile
Every plan report SHALL give, for the `PROVIDER` items and separately for all items:
- the item count and the distinct-unit count
- source code points, counted once per distinct unit
- context code points

Context code points are the code points of each request group's verbatim ancestor texts, counted once per group. These figures SHALL NOT need an estimate profile.

#### Scenario: Code points counted once per unit
- **GIVEN** two `PROVIDER` items sharing a unit with source text `A𝔄` (two code points) and one item with source text `Rain`
- **WHEN** a plan is previewed without `--profile`
- **THEN** it reports 3 items, 2 units and 6 source code points

#### Scenario: Siblings share their context
- **GIVEN** two sibling gaps under the ancestor chain `Day > Weather`
- **WHEN** a plan is previewed
- **THEN** the context of that group is counted once, as 10 code points

### Requirement: Estimate profile file
`--profile <file>` SHALL read a local UTF-8 JSON estimate profile with format `repertory-estimate-profile` and version 1. Parsing SHALL be strict: no unknown or duplicate fields, exact types, and monetary values and ratios as decimal strings. A malformed profile SHALL exit with code 3 and write nothing. A missing file SHALL exit with code 2. The file SHALL be opened read-only.

#### Scenario: Unknown field rejected
- **GIVEN** a profile with an extra field `discount`
- **WHEN** the user runs `repertory plan preview --dataset <id> --profile profile.json`
- **THEN** stderr names `discount`
- **AND** the process exits with code 3

#### Scenario: Monetary value as a JSON number
- **GIVEN** a profile whose price is the JSON number `25.0`
- **WHEN** a plan is previewed with it
- **THEN** stderr states that the price must be a decimal string
- **AND** the process exits with code 3

### Requirement: Dated prices in one currency per role
Each priced role (`translation`, `verification`, `repair`) SHALL state:
- the provider and model as given
- an ISO 8601 effective date and an ISO 4217 currency
- a unit: `CHARACTER` with a price per million, or `TOKEN` with input and output prices per million

A price without a date or a currency SHALL be rejected with exit code 3. The application SHALL contain no built-in prices.

#### Scenario: Price without a currency
- **GIVEN** a profile whose translation price has no currency
- **WHEN** a plan is previewed with it
- **THEN** stderr names the missing currency
- **AND** the process exits with code 3

#### Scenario: Profile pinned in the plan
- **WHEN** a plan is created with a profile
- **THEN** the plan records the profile's SHA-256 and its parsed content
- **AND** `plan show` reports the same estimates after the profile file is deleted

### Requirement: Request estimate
With a profile that states `maxItemsPerRequest` and `maxCodePointsPerRequest`, `PROVIDER` units SHALL be grouped by identical ancestor context in plan order. Each group is split into requests within both limits, counting source and context code points. Without those limits, requests SHALL be `UNKNOWN`.

#### Scenario: Group split by item limit
- **GIVEN** five sibling `PROVIDER` units and `maxItemsPerRequest` 2
- **WHEN** a plan is previewed with that profile
- **THEN** 3 requests are estimated for that group

#### Scenario: Unit larger than the code point limit
- **GIVEN** a unit whose source and context exceed `maxCodePointsPerRequest`
- **WHEN** a plan is previewed
- **THEN** that unit forms its own request and the report counts it as oversized

### Requirement: Character-priced cost
For a `CHARACTER` role, billed characters SHALL be the source code points of its units. Context code points are added only when the role states `contextBilled` true. Cost SHALL be billed characters times the price per million, computed exactly and rounded up to six decimal places.

#### Scenario: Context not billed
- **GIVEN** 1,000,000 source code points, 300,000 context code points, a price of `20.00` EUR per million and `contextBilled` false
- **WHEN** the translation cost is estimated
- **THEN** it is `20.000000` EUR

### Requirement: Token-priced cost
For a `TOKEN` role, tokens SHALL come only from profile assumptions:
- input: source and context code points / `codePointsPerToken`, plus `requestOverheadTokens` per request and `itemOverheadTokens` per unit
- output: source code points × `outputCodePointRatio` / `codePointsPerToken`, plus `outputTokensPerItem` per unit

Totals round up to whole tokens. A missing assumption makes the role's tokens and cost `UNKNOWN`.

#### Scenario: Missing token ratio
- **GIVEN** a `TOKEN`-priced translation role without `codePointsPerToken`
- **WHEN** a plan is previewed
- **THEN** the translation tokens and cost are `UNKNOWN`, with reason `MISSING_ASSUMPTION:codePointsPerToken`
- **AND** the source code points are still reported

### Requirement: Bounded verification and repair
Let the population be the `PROVIDER` and `MEMORY` items. The sampled count SHALL be 2 % of the population, rounded up, between 20 and 200, and capped by the population. The expected verification count adds `highRiskShare` of the population. Repairs SHALL be `repairShare` of the verified items, times `maxRepairAttempts` (at most 2). Each repair is costed as one translation and one verification of that item.

#### Scenario: Sample bounds
- **GIVEN** a population of 55,318 items and `highRiskShare` `0`
- **WHEN** verification is estimated
- **THEN** 200 items are verified
- **AND** with a population of 300 items, 20 are verified

#### Scenario: Repair attempts above the policy limit
- **GIVEN** a profile with `maxRepairAttempts` 3
- **WHEN** a plan is previewed with it
- **THEN** stderr states that at most 2 repair attempts are allowed
- **AND** the process exits with code 3

### Requirement: Upper-bound cost
Next to the expected cost, the report SHALL give an upper bound. The upper bound assumes every population item is verified and repaired `maxRepairAttempts` times, with each repair followed by a verification.

#### Scenario: Upper bound above the expected cost
- **GIVEN** a fully priced profile with `highRiskShare` `0.1` and `repairShare` `0.05`
- **WHEN** a plan is previewed
- **THEN** for every currency the upper bound is at least the expected cost

### Requirement: Unknown costs reported, never zero
Every component whose price or assumption is missing SHALL be reported as `UNKNOWN` with a reason, for example when no profile is given. A total that includes an unknown component SHALL be `UNKNOWN`, and the report SHALL also give the known partial sum. Memory-only plans SHALL report provider, verification and repair costs as zero.

#### Scenario: No profile
- **WHEN** a plan with provider items is previewed without `--profile`
- **THEN** requests, tokens and every cost are `UNKNOWN` with reason `NO_PROFILE`
- **AND** the process exits with code 0

### Requirement: Totals per currency
Costs SHALL be totaled per currency in code-point order of the currency code, and never converted. Amounts SHALL be printed as decimal strings.

#### Scenario: Two currencies
- **GIVEN** translation priced in `EUR` and verification and repair in `USD`
- **WHEN** a plan is previewed
- **THEN** the report has one `EUR` total and one `USD` total, with no combined amount

### Requirement: Budget comparison
`--budget <CURRENCY>:<amount>` SHALL compare the expected cost and the upper bound in that currency with the amount, giving `WITHIN`, `EXCEEDS` or `UNKNOWN` for each. The result is `UNKNOWN` when any cost component is unknown or in another currency. The comparison SHALL be reported only and never enforced. A malformed budget SHALL exit with code 2.

#### Scenario: Budget in another currency
- **GIVEN** costs in `USD` only
- **WHEN** a plan is previewed with `--budget EUR:100.00`
- **THEN** both budget results are `UNKNOWN`, with reason `CURRENCY_MISMATCH`

#### Scenario: Malformed budget
- **WHEN** the user passes `--budget 100`
- **THEN** stderr names the expected `<CURRENCY>:<amount>` form
- **AND** the process exits with code 2

### Requirement: Estimates state their basis
Every estimate SHALL name rule `estimate-v1` and the profile digest. It SHALL state that code points approximate provider-billed characters, that estimates are not bills, and that provider billing rules are not verified until the provider adapters exist.

#### Scenario: Basis in JSON
- **WHEN** a plan is previewed with `--json` and a profile
- **THEN** the estimate object names `estimate-v1`, the profile SHA-256 and `basis` `ESTIMATE_NOT_BILL`
