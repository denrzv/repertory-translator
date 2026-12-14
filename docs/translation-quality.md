# Translation and quality policy

## Automation-first
MVP uses DeepL only for real translation and mock for offline tests. First run a small quality pilot using the existing CLI. Then implement only essential local checks justified by observed errors. No mandatory paid LLM verifier, automatic repair, cross-provider fallback or exhaustive manual approval. Preserve unresolved concerns; neither provider agreement nor heuristic checks prove semantic accuracy.

## Translation contract
Translate the leaf rubric label into concise Russian, using complete ancestor path without appending it to the output. Preserve anatomy, laterality, sensation, duration, direction, time, negation, modality and comparative qualifiers. Do not invent symptoms, expand unknown abbreviations, modernize meaning, or alter remedy codes/grades. Flag ambiguous historical terms. Glossary entries may be context scoped; retain their provenance. External DeepL glossaries are explicitly disabled in MVP; do not silently drop terms from already approved requests. Use settings that disable external glossaries and report provider capability omissions.

Illustrative, unverified terminology seeds: stitching pain → колющая боль; drawing pain → тянущая боль; burning pain → жгучая боль; worse from motion → ухудшение при движении; better from pressure → улучшение при надавливании. Not universally interchangeable across contexts.

## Essential checks

1. Reuse existing structural checks for every response: exact ID/order mapping, nonempty translations, explicit failures, no unexpected markup or full-path duplication, source checksum/hierarchy invariant. Short Latin labels may be valid.
2. Flag detectable risks: negation, left/right, better/worse, numbers/time, rare historical terms, abbreviations, glossary conflict, extreme length ratios and inconsistent same-context translations. Pilot findings determine which simple checks are worth implementing. Language detection is advisory for short labels.
3. Produce a concise local report. Preserve unresolved findings and provenance. No automatic repair loop or separate verification engine in MVP.

## Quality states

MACHINE_TRANSLATED (structurally valid), AUTO_CHECKED (passed explicitly configured automated checks), FLAGGED (unresolved concern), HUMAN_VERIFIED (explicit human review only), FAILED (no valid candidate), STALE (source/context/policy changed). Separate execution from quality. Automated checks never set HUMAN_VERIFIED and do not establish clinical validity.

## Review

Optional review cap of 20 per dataset, configurable to zero. Prefer critical concerns and a reproducible representative sample. Report all findings even when review is capped. Independent external semantic verification, automatic repair, advanced glossary correction and rollback are deferred.

## Pilot

About 80 labels with context. For permitted Synthesis, use 40 natural gaps and 40 held-out controls. Keep held-out answers out of memory, glossary and request context. Use synthetic or explicitly permitted text if rights are unknown. Run DeepL using existing CLI, record coverage, settings, failures, latency, usage, estimated cost and terminology/context errors. Optional small blinded human assessment where possible. No mandatory OpenAI comparison or benchmark framework; no claim of validated accuracy without reference judgments.

## Cost

Reuse delivered planning and accounting. Record actual reported usage separately from estimated costs and bills. Preserve explicit opt-in, rights and budget reservation. No real data or generated translations in Git. Local export does not authorize redistribution.

## References
- https://developers.deepl.com/api-reference/translate
- https://developers.deepl.com/api-reference/multilingual-glossaries
- https://platform.openai.com/docs/guides/structured-outputs
- https://platform.openai.com/docs/pricing
- https://themqm.org/

## Source-specific rules

The leaf contract applies to explicit trees. For FLAT_PATH assess a complete display path or a remaining phrase plus its separately translated chapter. See [strategies](translation-strategies.md). Check each condition against its own polarity, including rows with both improvement and worsening.

Treat supplied labels as IMPORTED with independent UNVERIFIED status unless further evidence exists. An exhaustive audit of supplied labels is deferred; preserve originals and flag any observed issues separately. Preserve all originals and findings. Keep a denominator for labels, complete paths and complete paths with remedy links. A filled field says nothing about semantic accuracy.

For the first Synthesis benchmark follow [the discovery protocol](discovery/synthesis.md). Use synthetic data for CI. Keep withheld answers out of provider context, memory, glossary and caches. Repeat using the same sample and policy versions. Report natural gaps separately from held-out controls.
