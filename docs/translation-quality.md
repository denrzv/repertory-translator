# Translation and quality policy

## Automation-first
Default: primary provider (initial candidate DeepL) plus independent LLM verifier for detected high-risk items and a reproducible sample of others. Strict profile can verify all rubrics. Select primary provider using benchmark evidence, not reputation alone. Provider agreement cannot prove correctness. No mandatory manual approval.

## Translation contract
Translate the leaf rubric label into concise Russian, using complete ancestor path without appending it to the output. Preserve anatomy, laterality, sensation, duration, direction, time, negation, modality and comparative qualifiers. Do not invent symptoms, expand unknown abbreviations, modernize meaning, or alter remedy codes/grades. Flag ambiguous historical terms. Glossary entries may be context scoped; approved entries override generic preferences.

Illustrative, unverified terminology seeds: stitching pain → колющая боль; drawing pain → тянущая боль; burning pain → жгучая боль; worse from motion → ухудшение при движении; better from pressure → улучшение при надавливании. Not universally interchangeable across contexts.

## Checks
1. Every response: exact ID set/order mapping, no missing/duplicate outputs, nonempty expected translations, no unexpected markup or full-path duplication, source checksum/hierarchy invariant. Short Latin labels may be valid.
2. Risk detection: negation, left/right, better/worse, numbers/time, rare historical terms, abbreviations, glossary conflict, extreme length ratios, inconsistent same-context translations. Language detection is advisory for short labels.
3. Independent semantic verifier receives original, ancestor path, translation, glossary and returns structured severity, category, explanation and proposed correction. Categories: accuracy, omission/addition, terminology, context, grammar. Model confidence is not calibrated; back-translation is optional evidence only.
4. Escalate conflicts to alternate provider within budget; revalidate; at most two repair attempts. Unresolved records remain flagged and are not represented as human-reviewed.

## Quality states
MACHINE_TRANSLATED (structurally valid), AUTO_CHECKED (passed configured automated checks), FLAGGED (unresolved concern), HUMAN_VERIFIED (explicit human review only), FAILED (no valid candidate), STALE (source/context/policy changed). Separate execution states from candidate quality. Machine checking never sets HUMAN_VERIFIED.

## Review
Default manual cap 20 per dataset; configurable to zero. Rank critical semantic conflicts first, recurring high-impact terms second, stratified random samples third. Report all findings even when review queue is truncated. Default automated baseline sample: 2%, min 20, max 200, capped by population; verify all detected high-risk items in addition. Use deterministic seed. Allow glossary corrections with preview of affected IDs, targeted retranslation and rollback.

## Benchmark
60–100 rubrics stratified by language, chapters, depth, modality, ambiguity and historical terms. Freeze source IDs/context; compare DeepL and OpenAI with equivalent allowed context, record settings, failures, latency, cost and error categories (MQM-inspired). Blind-review a small subset where possible. No validated accuracy claim without reference judgments. Store synthetic fixtures in Git, actual text only when rights permit.

## Cost
Plan actual source characters, context size, cache hit count, estimated tokens, request count and conservative repair/verification allowance. Version pricing by effective date and currency. Separate actual reported usage from estimates and bills. Check provider capabilities before using context/glossary/structured outputs. Export coverage, unresolved IDs, findings by severity, sample selection, costs, cache hits and policy version.

## References
- https://developers.deepl.com/api-reference/translate
- https://developers.deepl.com/api-reference/multilingual-glossaries
- https://platform.openai.com/docs/guides/structured-outputs
- https://platform.openai.com/docs/pricing
- https://themqm.org/

## Source-specific rules

The leaf contract applies to explicit trees. For FLAT_PATH assess a complete display path or a remaining phrase plus its separately translated chapter. See [strategies](translation-strategies.md). Check each condition against its own polarity, including rows with both improvement and worsening.

Treat supplied labels as IMPORTED with independent UNVERIFIED status unless further evidence exists. Audit missing ancestors, corrupted strings, unexpected mixed scripts and source disagreements separately. Preserve all originals and findings. Keep a denominator for labels, complete paths and complete paths with remedy links. A filled field says nothing about semantic accuracy.

For the first Synthesis benchmark follow [the discovery protocol](discovery/synthesis.md). Use synthetic data for CI. Keep withheld answers out of provider context, memory, glossary and caches. Repeat using the same sample and policy versions. Report natural gaps separately from held-out controls.
