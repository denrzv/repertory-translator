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
