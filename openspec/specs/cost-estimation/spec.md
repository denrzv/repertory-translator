# cost-estimation Specification

## Purpose

Estimates, offline and before any provider exists, the volume and cost a plan would incur: source, context, glossary and hint code points, requests, tokens, and verification and repair under the quality policy. It uses only explicit, dated prices and stated assumptions. It reports every unknown component as unknown rather than zero, and it never presents an estimate as a bill or a billing bound.

## Requirements

### Requirement: Volume components
Every plan report SHALL give these code-point components for the `PROVIDER` items and separately for all scheduled items, without needing an estimate profile:
- `SOURCE`: the verbatim source text
- `CONTEXT`: the verbatim ancestor texts
- `GLOSSARY`: source and target terms of the transmitted glossary entries
- `HINTS`: the transmitted memory hint forms

#### Scenario: Glossary and hints counted
- **GIVEN** a `PROVIDER` item with one transmitted glossary entry `drawing` → `тянущая` and one transmitted hint form `ночью`
- **WHEN** a plan is previewed
- **THEN** its `GLOSSARY` component is 14 code points and its `HINTS` component is 5 code points

### Requirement: Volume counting
The report SHALL give the item count, the distinct-unit count, the distinct effective-input count and the number of hint forms excluded by rights. Components SHALL be counted once per distinct effective input. `CONTEXT` SHALL be counted once per request group in the volume report.

#### Scenario: Code points counted once per effective input
- **GIVEN** two `PROVIDER` items sharing an effective input with source text `A𝔄` (two code points), and one item with source text `Rain`, none with glossary entries or hints
- **WHEN** a plan is previewed without `--profile`
- **THEN** it reports 3 items, 2 units, 2 effective inputs and 6 `SOURCE` code points

#### Scenario: Siblings share their context
- **GIVEN** two sibling gaps under the ancestor chain `Day > Weather`
- **WHEN** a plan is previewed
- **THEN** the context of that group is counted once, as 10 code points

### Requirement: Expected output volume
The expected output of an item SHALL be `ceil(SOURCE × outputCodePointRatio)` code points, with `outputCodePointRatio` from the profile's assumptions. Without the ratio, the output volume and every line that needs it SHALL be `UNKNOWN` with reason `MISSING_ASSUMPTION:outputCodePointRatio`, while the other components are still reported.

#### Scenario: Output ratio missing
- **GIVEN** a profile without `outputCodePointRatio` and a `CHARACTER`-priced translation role billing `SOURCE`
- **WHEN** a plan with `PROVIDER` items is previewed
- **THEN** the translation cost is known
- **AND** the verification and repair lines for `PROVIDER` subjects are `UNKNOWN` with reason `MISSING_ASSUMPTION:outputCodePointRatio`

### Requirement: Estimate profile file
`--profile <file>` SHALL read a local UTF-8 JSON estimate profile with format `repertory-estimate-profile` and version 1, opened read-only. A missing file SHALL exit with code 2. An optional top-level `note` string SHALL be accepted and reported.

#### Scenario: Missing profile file
- **WHEN** the user runs `repertory plan preview --dataset <id> --profile absent.json`
- **THEN** stderr names `absent.json`
- **AND** the process exits with code 2

### Requirement: Strict profile parsing
Profile parsing SHALL be strict: no unknown or duplicate fields, exact types, and monetary values and ratios as decimal strings. Every section and field SHALL be optional, but a present value SHALL be valid. A malformed profile SHALL exit with code 3 and write nothing.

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

#### Scenario: Billed component not valid for the role
- **GIVEN** a `CHARACTER`-priced translation role with `billedComponents` `["SOURCE", "CANDIDATE"]`
- **WHEN** a plan is previewed with it
- **THEN** stderr states that `CANDIDATE` is not an input of the translation role
- **AND** the process exits with code 3

### Requirement: Dated prices in one currency per role
Each priced role (`translation`, `verification`, `repair`) SHALL state:
- the provider and model as given
- an ISO 8601 effective date and an ISO 4217 currency
- a unit: `CHARACTER` with a price per million and `billedComponents`, or `TOKEN` with input and output prices per million and token assumptions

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

### Requirement: ISO 4217 currencies
A profile price currency SHALL be an assigned ISO 4217 alphabetic code, matched case-sensitively. A currency that is well formed but not assigned, or not in upper case, SHALL be rejected with exit code 3.

#### Scenario: Currency not in ISO 4217
- **GIVEN** a profile whose translation price has the currency `ABC`, or the lower-case `eur`
- **WHEN** a plan is previewed with it
- **THEN** stderr states that the currency must be an ISO 4217 code
- **AND** the process exits with code 3

### Requirement: Request estimate
With a profile that states `maxItemsPerRequest` and `maxCodePointsPerRequest`, the distinct `PROVIDER` effective inputs SHALL be grouped by identical ancestor context in plan order. Each group is split into requests within both limits, where a request's code points are its context once plus the `SOURCE`, `GLOSSARY` and `HINTS` of each item. Without a limit, requests and every line that needs them SHALL be `UNKNOWN` with reason `MISSING_BATCHING:<name>`.

#### Scenario: Group split by item limit
- **GIVEN** five sibling `PROVIDER` effective inputs and `maxItemsPerRequest` 2
- **WHEN** a plan is previewed with that profile
- **THEN** 3 requests are estimated for that group

#### Scenario: Item larger than the code point limit
- **GIVEN** an item whose context, source, glossary and hints together exceed `maxCodePointsPerRequest`
- **WHEN** a plan is previewed
- **THEN** that item forms its own request and the report counts it as oversized

### Requirement: Role inputs and outputs
Each role SHALL be estimated from these components:

| Role | Input | Output |
|---|---|---|
| translation | `SOURCE`, `CONTEXT` per request, `GLOSSARY`, `HINTS` | expected output |
| verification | `SOURCE`, `CONTEXT`, `GLOSSARY`, `CANDIDATE` | `outputTokensPerItem` per item |
| repair | `SOURCE`, `CONTEXT`, `GLOSSARY`, `HINTS`, `CANDIDATE` | expected output |

#### Scenario: Verification excludes hints
- **GIVEN** a `PROVIDER` item with one transmitted hint form
- **WHEN** its verification volume is estimated
- **THEN** the hint's code points are not part of the verification input

### Requirement: Candidate and overhead
`CANDIDATE` SHALL be the expected output for `PROVIDER` subjects and the reused form for `MEMORY` subjects. Verification and repair SHALL count the full context per item. Prompt and schema overhead SHALL be stated only as `requestOverheadTokens` and `itemOverheadTokens` on `TOKEN` roles.

#### Scenario: Memory subject verified with its reused form
- **GIVEN** a `MEMORY` item with source `night` and reused form `ночью`, and a fully priced profile
- **WHEN** its verification volume is estimated
- **THEN** its `CANDIDATE` component is 5 code points, independent of `outputCodePointRatio`

### Requirement: Character-priced cost
For a `CHARACTER` role, billed characters SHALL be the sum of the role's input components listed in its `billedComponents`. Cost SHALL be billed characters times the price per million, computed exactly and rounded up to six decimal places. A `CHARACTER` role without `billedComponents` SHALL make its lines `UNKNOWN` with reason `MISSING_ASSUMPTION:billedComponents`.

#### Scenario: Context not billed
- **GIVEN** 1,000,000 `SOURCE` code points, 300,000 `CONTEXT` code points, a price of `20.00` EUR per million and `billedComponents` `["SOURCE"]`
- **WHEN** the translation cost is estimated
- **THEN** it is `20.000000` EUR

#### Scenario: Glossary billed
- **GIVEN** the same volumes plus 50,000 `GLOSSARY` code points and `billedComponents` `["SOURCE", "GLOSSARY"]`
- **WHEN** the translation cost is estimated
- **THEN** it is `21.000000` EUR

### Requirement: Token-priced cost
For a `TOKEN` role, tokens SHALL come only from profile assumptions:
- input: `ceil(input code points / codePointsPerToken)`, plus `requestOverheadTokens` per request and `itemOverheadTokens` per item
- output: `ceil(expected output code points / codePointsPerToken)` plus `outputTokensPerItem` per item; for verification, `outputTokensPerItem` per item only

A missing assumption SHALL make the role's tokens and cost `UNKNOWN` with the assumption named as reason.

#### Scenario: Missing token ratio
- **GIVEN** a `TOKEN`-priced translation role without `codePointsPerToken`
- **WHEN** a plan is previewed
- **THEN** the translation tokens and cost are `UNKNOWN`, with reason `MISSING_ASSUMPTION:codePointsPerToken`
- **AND** the code-point components are still reported

### Requirement: Token cost rounded once per line
A `TOKEN` line's cost SHALL be the exact input tokens × input price plus the exact output tokens × output price, per million, rounded up to scale 6 once for the line, never once per charge.

#### Scenario: Token line rounded once
- **GIVEN** a `TOKEN` line with 1 input token and 1 output token, each priced at `0.1` per million
- **WHEN** it is estimated
- **THEN** its cost is `0.000001`, not `0.000002`

### Requirement: Verification population
The verification population `N` SHALL be the number of distinct verification subjects: one per distinct `PROVIDER` effective input and one per distinct unit and reused form of `MEMORY` items, counting only subjects whose remote verification is not blocked under the estimation hypothesis. Blocked subjects SHALL be counted by reason, and every verification and repair line SHALL state the count it excludes. `N` SHALL never exceed the number of scheduled `PROVIDER` and `MEMORY` items.

#### Scenario: Memory item with non-transmittable evidence
- **GIVEN** one `PROVIDER` item and one `MEMORY` item whose reused form is supported by evidence whose external processing is `DENIED`
- **WHEN** a plan is previewed
- **THEN** `N` is 1
- **AND** one subject is reported as blocked with reason `EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED`

#### Scenario: Shared effective input verified once
- **GIVEN** three `PROVIDER` items, two of which share an effective input
- **WHEN** a plan is previewed
- **THEN** `N` is 2

### Requirement: Verification counts
Rule `estimate-v1` SHALL fix the policy baseline (2 %, 20–200, capped by the population) and verify high-risk items in addition, rounding up to integers. The expected scenario SHALL use:
- high-risk `H = ceil(highRiskShare × N)`
- baseline target `B = min(200, max(20, ceil(0.02 × N)))`
- baseline sample `S = min(B, N − H)`, drawn from subjects that are not high-risk
- verified `V = H + S`

The conservative scenario SHALL use `V = N`.

#### Scenario: Large population without high-risk items
- **GIVEN** `N` 55,318 and `highRiskShare` `0`
- **WHEN** the expected verification is estimated
- **THEN** `H` is 0, `S` is 200 and `V` is 200

#### Scenario: Minimum sample above the population
- **GIVEN** `N` 1 and `highRiskShare` `0`
- **WHEN** the expected verification is estimated
- **THEN** `V` is 1

#### Scenario: Small population with a high-risk item
- **GIVEN** `N` 10 and `highRiskShare` `0.1`
- **WHEN** the expected verification is estimated
- **THEN** `H` is 1, `S` is 9 and `V` is 10

#### Scenario: Medium population at the minimum
- **GIVEN** `N` 300 and `highRiskShare` `0`
- **WHEN** the expected verification is estimated
- **THEN** `V` is 20

#### Scenario: Everything high-risk
- **GIVEN** `N` 50 and `highRiskShare` `1`
- **WHEN** the expected verification is estimated
- **THEN** `H` is 50, `S` is 0 and `V` is 50

#### Scenario: Nearly everything high-risk
- **GIVEN** `N` 1,000 and `highRiskShare` `0.99`
- **WHEN** the expected verification is estimated
- **THEN** `H` is 990, `S` is 10 and `V` is 1,000

#### Scenario: Empty population
- **GIVEN** a plan with no verification subject at all, neither eligible nor blocked by rights
- **WHEN** it is previewed with or without a profile
- **THEN** `V`, `R` and `A` are 0 in both scenarios
- **AND** every verification and repair line is `ZERO_NO_OPERATIONS`

#### Scenario: Population emptied by rights
- **GIVEN** a plan whose every verification subject is blocked by rights
- **WHEN** it is previewed with a fully priced profile with `maxRepairAttempts` greater than 0
- **THEN** `N`, `V`, `R` and `A` are 0 in both scenarios
- **AND** every verification and repair line is `BLOCKED_BY_RIGHTS`, never `ZERO_NO_OPERATIONS`

### Requirement: Repair counts
The expected scenario SHALL use repaired `R = ceil(repairShare × V)` and attempts `A = R × maxRepairAttempts`. The conservative scenario SHALL use `R = N` and `A = N × maxRepairAttempts`. Each attempt SHALL be estimated as one repair operation and one verification of the repaired output. `maxRepairAttempts` SHALL be 0, 1 or 2.

#### Scenario: Large population with high-risk items
- **GIVEN** `N` 55,318, `highRiskShare` `0.1`, `repairShare` `0.05` and `maxRepairAttempts` 2
- **WHEN** the expected verification and repair are estimated
- **THEN** `H` is 5,532, `S` is 200 and `V` is 5,732
- **AND** `R` is 287 and `A` is 574

#### Scenario: Repair attempts above the policy limit
- **GIVEN** a profile with `maxRepairAttempts` 3
- **WHEN** a plan is previewed with it
- **THEN** stderr states that at most 2 repair attempts are allowed
- **AND** the process exits with code 3

#### Scenario: No repair attempts
- **GIVEN** a profile with `maxRepairAttempts` 0 and no repair role
- **WHEN** a plan with `PROVIDER` items is previewed
- **THEN** every repair line is `ZERO_NO_OPERATIONS`, not `UNKNOWN`

#### Scenario: No repair attempts with a population blocked by rights
- **GIVEN** a fully priced profile with `maxRepairAttempts` 0 and a plan whose every verification subject is blocked by rights
- **WHEN** it is previewed
- **THEN** the verification lines are `BLOCKED_BY_RIGHTS`
- **AND** every repair and repair verification line is `ZERO_NO_OPERATIONS`, without currency and without excluded subjects

### Requirement: Sampled volumes
For a count `C` of verification or repair operations over `N` subjects, each component's volume SHALL be `ceil(C × Σcomponent / N)` over the population, which is the exact sum when `C = N`. Their requests SHALL be `max(ceil(C / maxItemsPerRequest), ceil(input code points / maxCodePointsPerRequest))`.

#### Scenario: Mean-scaled sample
- **GIVEN** `N` 4 subjects with 10, 10, 20 and 40 `SOURCE` code points, and `V` 2
- **WHEN** the expected verification volume is estimated
- **THEN** its `SOURCE` component is 40 code points

### Requirement: Zero, known and unknown cost lines
Each cost line SHALL be evaluated in this order:
1. `ZERO_NO_OPERATIONS`, without currency, when no operation exists at all, neither eligible nor blocked by rights, including repair and repair verification disabled by `maxRepairAttempts` 0
2. `BLOCKED_BY_RIGHTS`, without currency and with the blocked count and reasons, when every operation is blocked by rights
3. `UNKNOWN`, listing every missing role, price, assumption or batching limit it needs
4. otherwise a known amount in the role's currency

#### Scenario: Blocked operations are not zero
- **GIVEN** a plan whose only scheduled items are `MEMORY` items whose reused forms are supported by evidence with external processing `DENIED`
- **WHEN** it is previewed with a fully priced profile
- **THEN** the verification lines are `BLOCKED_BY_RIGHTS` with the blocked subject count and reason `EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED`
- **AND** no verification line is `ZERO_NO_OPERATIONS`

#### Scenario: No profile
- **WHEN** a plan with provider items is previewed without `--profile`
- **THEN** requests, tokens and every cost line with operations are `UNKNOWN` with reason `NO_PROFILE`
- **AND** the process exits with code 0

#### Scenario: Memory-only plan without a profile
- **WHEN** a memory-only plan is previewed without `--profile`
- **THEN** every translation, verification and repair line is `ZERO_NO_OPERATIONS`
- **AND** no total is `UNKNOWN`

### Requirement: Representable estimates
Every token, request, code-point and repair-attempt count of an estimate SHALL fit a signed 64-bit integer. When the profile values and the plan's volumes produce a count that does not, `plan preview` and `plan create` SHALL exit with code 3 with a diagnostic on stderr, print nothing on stdout and store no plan. An estimate SHALL never report a wrapped or negative count or cost.

#### Scenario: Token overhead overflows the input tokens
- **GIVEN** a plan with at least one `PROVIDER` item whose source text is not empty
- **AND** a profile whose `TOKEN`-priced verification role has `codePointsPerToken` `3.0` and `requestOverheadTokens` 9,223,372,036,854,775,807 (the largest signed 64-bit value)
- **WHEN** the plan is previewed with `--json`
- **THEN** the conservative verification has at least 1 request and at least 1 input token from code points, so its input tokens would exceed the largest signed 64-bit value
- **AND** stderr states that the estimate is not representable
- **AND** stdout is empty and the process exits with code 3

#### Scenario: Largest representable token count
- **GIVEN** a `TOKEN`-priced translation role with `codePointsPerToken` `1`, `requestOverheadTokens` 9,223,372,036,854,775,806 and no item overhead
- **WHEN** one `PROVIDER` item with 1 source code point is estimated in 1 request
- **THEN** its input tokens are exactly 9,223,372,036,854,775,807 and its cost is a known positive amount

### Requirement: Cost totals with unknown, zero and blocked lines
A total SHALL be `UNKNOWN` when any of its lines is `UNKNOWN`, and the report SHALL also give the known partial sum. `ZERO_NO_OPERATIONS` and `BLOCKED_BY_RIGHTS` lines SHALL add nothing to any currency total.

#### Scenario: Unknown line in a total
- **GIVEN** a known translation cost of `20.000000` EUR and an `UNKNOWN` repair line in `EUR`
- **WHEN** the expected `EUR` total is reported
- **THEN** it is `UNKNOWN` with a known partial sum of `20.000000`

### Requirement: Totals disclose blocked work
Each scenario total SHALL state its workload coverage: `COMPLETE` when no line is `BLOCKED_BY_RIGHTS` and no line excludes blocked subjects, otherwise `PARTIAL` with the blocked operation and excluded subject counts by role and reason. A `PARTIAL` total SHALL be labeled as the cost of the eligible work only, never as the cost of the requested workload.

#### Scenario: Partially blocked verification
- **GIVEN** a fully priced profile, one `PROVIDER` item and one `MEMORY` item whose reused form is supported by evidence with external processing `DENIED`
- **WHEN** a plan is previewed with `--json`
- **THEN** each scenario total states coverage `PARTIAL` with 1 excluded verification subject and reason `EVIDENCE_EXTERNAL_PROCESSING_NOT_PERMITTED`
- **AND** the text output labels the totals as covering eligible work only

### Requirement: Expected and conservative scenarios
The report SHALL give an `EXPECTED` scenario from the shares and a `CONSERVATIVE` scenario in which every subject is verified and repaired `maxRepairAttempts` times. Translation lines SHALL be the same in both. The conservative scenario SHALL NOT need `highRiskShare` or `repairShare`. The report SHALL state that neither scenario is a guaranteed bound on billing.

#### Scenario: Conservative scenario at least the expected one
- **GIVEN** a fully priced profile with `highRiskShare` `0.1` and `repairShare` `0.05`
- **WHEN** a plan is previewed
- **THEN** for every currency the conservative total is at least the expected total
- **AND** the estimate states `NOT_A_BILLING_BOUND`

#### Scenario: Shares missing
- **GIVEN** a fully priced profile without `highRiskShare`
- **WHEN** a plan with `PROVIDER` items is previewed
- **THEN** the expected verification lines are `UNKNOWN` with reason `MISSING_ASSUMPTION:highRiskShare`
- **AND** the conservative verification lines are known

### Requirement: Totals per currency
Costs SHALL be totaled per currency and scenario, in code-point order of the currency code, and never converted. Amounts SHALL be printed as decimal strings.

#### Scenario: Two currencies
- **GIVEN** translation priced in `EUR` and verification and repair in `USD`
- **WHEN** a plan is previewed
- **THEN** each scenario has one `EUR` total and one `USD` total, with no combined amount

### Requirement: Budget comparison
`--budget <CURRENCY>:<amount>` SHALL compare the expected and the conservative totals in that currency with the amount, giving `WITHIN`, `EXCEEDS` or `UNKNOWN` for each. The result is `UNKNOWN` when any line of that scenario is unknown or priced in another currency. The comparison SHALL be reported only and never enforced. A malformed budget, or one whose currency is not an ISO 4217 code, SHALL exit with code 2.

#### Scenario: Budget in another currency
- **GIVEN** costs in `USD` only
- **WHEN** a plan is previewed with `--budget EUR:100.00`
- **THEN** both budget results are `UNKNOWN`, with reason `CURRENCY_MISMATCH`

#### Scenario: Malformed budget
- **WHEN** the user passes `--budget 100`
- **THEN** stderr names the expected `<CURRENCY>:<amount>` form
- **AND** the process exits with code 2

#### Scenario: Budget currency not in ISO 4217
- **WHEN** the user passes `--budget ABC:100`
- **THEN** stderr states that `ABC` is not an ISO 4217 currency code
- **AND** the process exits with code 2

### Requirement: Budget over partial totals
For a `PARTIAL` total, the budget result SHALL be `EXCEEDS` when the partial total already exceeds the amount, and otherwise `UNKNOWN` with reason `BLOCKED_WORK_EXCLUDED` and the excluded counts, never `WITHIN`.

#### Scenario: Budget with blocked work
- **GIVEN** a `PARTIAL` expected total of `5.000000` EUR
- **WHEN** a plan is previewed with `--budget EUR:100.00`
- **THEN** the expected budget result is `UNKNOWN` with reason `BLOCKED_WORK_EXCLUDED` and the excluded counts, not `WITHIN`

### Requirement: Estimates state their basis
Every estimate SHALL name rule `estimate-v1` and the profile digest. It SHALL state that code points approximate provider-billed characters, that estimates are not bills and not billing bounds, and that provider billing rules are not verified until the provider adapters exist. Estimates SHALL be computed without network access and without provider-specific rules.

#### Scenario: Basis in JSON
- **WHEN** a plan is previewed with `--json` and a profile
- **THEN** the estimate object names `estimate-v1`, the profile SHA-256, `basis` `ESTIMATE_NOT_BILL` and `NOT_A_BILLING_BOUND`

### Requirement: Hypothetical estimates are not permission
When the target snapshot does not permit external processing, estimates SHALL be computed as if it did, without changing any recorded right or item eligibility, and the estimate SHALL state `dispatchHypothesis` `TARGET_SNAPSHOT_AUTHORIZATION_ASSUMED`. Every output that shows such an estimate SHALL show, in the same section, that the plan is not dispatchable with its reason and that the estimate grants no permission to send data. Evidence from other snapshots SHALL keep its recorded rights.

#### Scenario: Estimate for a snapshot with unknown rights
- **GIVEN** a snapshot imported without `--rights` and a fully priced profile
- **WHEN** a plan with `PROVIDER` items is previewed with `--json`
- **THEN** the translation cost is a known amount
- **AND** the estimate object states `dispatchHypothesis` `TARGET_SNAPSHOT_AUTHORIZATION_ASSUMED`
- **AND** the same estimate object states `dispatchable` false with reason `EXTERNAL_PROCESSING_NOT_PERMITTED`

#### Scenario: Hypothesis shown in text output
- **GIVEN** the same snapshot and profile
- **WHEN** the plan is previewed without `--json` or `--jsonl`
- **THEN** the estimate section states that the costs assume external processing would be permitted, that the snapshot does not permit it, and that the plan is not dispatchable

#### Scenario: No hypothesis for a permitted snapshot
- **GIVEN** a snapshot imported with `--rights external-processing=permitted`
- **WHEN** a plan with `PROVIDER` items is previewed with `--json`
- **THEN** the estimate object states no `dispatchHypothesis`
