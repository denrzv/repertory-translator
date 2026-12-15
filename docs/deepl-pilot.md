# M7 pilot of DeepL for Russian rubric labels

This [issue #6](https://github.com/denrzv/repertory-translator/issues/6) experiment uses the packaged M5 CLI from `f1e1320`. Only aggregate findings belong in Git. Inputs, references, settings, workspaces and translated text stay local.

## Sample and checks

The fixed synthetic fixture contains eight English parent contexts with ten leaves each. Forty leaves simulate gaps. The other forty have separate, unverified synthetic Russian references. The plan selects only the leaves. Offline preview matched all 80 source and parent pairs across eight requests. The preview showed that no hints, glossary entries, reused translations or control answers entered the requests.

The assessment subset was handpicked before translation. The one-based positions in input group order are 2/5, 3/6, 4/5, 5/6, 5/8, 4/5, 1/4 and 5/6. It covers one gap and one control per context. Check meaning, terminology, use of context and polarity, including time, direction, negation and laterality. Only controls have references. Record agreement separately for those eight cases. The exercise assesses fit in context without estimating the effect of adding context. The controls use even-numbered keys, and 12 of 16 assessment cases occupy positions four through six within their groups. This small, nonrandom sample cannot establish accuracy on historical material or clinical validity.

## Decision rule set before translation

Recommend DeepL for a further supervised trial only if all 80 leaves return valid candidates, no reviewed case loses or reverses a critical detail (negation, modality, side, anatomy, direction or time), and at least 14 of 16 preserve meaning and fit the parent without substantive editing. Count unresolved meaning as needing editing. Minor style differences alone do not fail a case. An incomplete run leaves quality undecided. Do not compare cohorts as if randomly assigned.

Keep row-level judgments local. Report coverage per cohort, wall time for the CLI run, reported characters, estimated cost and observed error types in aggregate. Only synthetic inputs are eligible for this Free trial. Check remaining quota before sending. Do not retry quota refusals.

## Offline rehearsal

Mock completed 80 of 80 items in two batches with 80 distinct exported row keys. DeepL preview grouped the same 1,738 source code points by context. The eight parent strings add 49 code points. The Free-only plan pins a zero monetary rate, uses a zero EUR budget and disables external glossaries. A successful preview cannot establish account eligibility or translation quality.

## Free API run on 2026-12-15

One authorized run used the Free endpoint, EN to RU, `quality_optimized`, one parent per request and no external glossary. The account usage endpoint showed 1,000,000 characters available before sending. The pilot cap was 2,000 characters and EUR 0. A separate localhost WireMock check exercised zero-price dispatch with a zero budget.

| Measure | Observed |
| --- | --- |
| Coverage | 40/40 simulated gaps and 40/40 controls, 80 distinct nonempty exports |
| Dispatch | 8/8 sequential batches succeeded, no retries, no unresolved charges |
| Elapsed time | 4.743 seconds for the whole CLI start command, including JVM startup |
| Usage | 1,738 reported characters, matching source length in every batch. The 49 context characters added no reported usage. |
| Cost | EUR 0 estimated and settled at the Free rate. No invoice verification. |

## Assessment and decision

An AI reviewer assessed the 16 fixed cases. This was neither blinded nor human validation. The reviewer had seen the synthetic controls during preparation, although the provider never received them. Fifteen cases fit without substantive editing. One negative symptom label could refer to a general tendency instead of the symptom during the episode. It retained negation but counted as needing an edit. No clear reversal of side, direction, time or polarity appeared in the subset. Exact string matches were 5/8 assessed controls and 8/40 controls overall. Synonyms and added parent wording can change that count without changing meaning.

The fixed subset cleared the numeric threshold. A separate exploratory scan of all 80 outputs found a material loss of qualification outside the subset. In two contexts partial relief became complete disappearance. Two digestive labels acquired a more specific anatomical location than their parent supplied. These observations are safety signals, not an error-rate estimate.

**Decision.** Keep DeepL as the sole candidate generator for supervised evaluation. The broader scan prevents an unconditional pass under the critical-detail rule. Do not accept unattended output or start a full chapter. For #5, prioritize flagging changes in the degree of relief and unsupported anatomical additions for review. Verify these examples on synthetic cases before implementing any automatic check. Do not infer a need for another provider or automatic repair from this sample.
