# Translation strategies

For explicit trees, translate a node label with its original ancestor chain as context. For flat paths use the full string as baseline and benchmark separate chapter context. Without context, DeepL read some Publicum Sleep paths as sentences, for example an imperative "Спи…" for `Sleep, …`. The opt-in DeepL setting `flatPathContext` sends a fixed description that names the chapter (rule `deepl-flat-context-v1`). The flags `SEGMENTS_MERGED` and `INCONSISTENT_HEADING` measure structural damage, so each strategy can be compared on the same chapter.
- **Context results on Sleep.** Context removed the misreadings, but DeepL then rewrote paths into fluent prose: merged segments rose from 77 to 121.
- **Segment strategy.** `plan create --flat-strategy segments` therefore translates each derived node, the remainder after the longest prefix that is itself a row, with its parent's verbatim path as context. The Russian path is assembled as `targetPath` from the run's translations, which keeps structure and makes shared headings consistent by construction.
- **Billed characters.** About 0.67M instead of 2.96M for all of Publicum.

Never reconstruct native hierarchy from translated punctuation.

| Operation | Behavior |
|---|---|
| FILL_MISSING | Default Synthesis plan. Preserve supplied labels. Schedule missing node labels only. |
| TRANSLATE_ALL | Default OOREP plan. Produce candidates without modifying originals. |
| RETRANSLATE | Preview selected keys and create revisions with rollback. |
| VERIFY_EXISTING | Produce a separate audit with no automatic corrections. |
| REPAIR_FLAGGED | Bound retries and retain unresolved findings. |
| MEMORY_ONLY | Offline constraint on planning and execution. Disable remote verification and fallback. Report unmatched work explicitly. |

Intersect filters for source, chapter, subtree, row key, term and state. Given an explicit tree, compute the missing ancestor set including the current row. A singleton credits one immediate path completion to its missing node. Sort descending by credit, then ascending by depth and numeric source ID, with row key as final tie-breaker. Recalculate for the next batch. Never sum overlapping blocked-subtree counts as expected completions.

Dry runs report preserved labels, projected gains, memory hits, unknowns, source code points, context size, requests, token assumptions and bounded verification and repair costs. Require explicit dated prices and currency before paid execution. Unknown billing outcomes require reconciliation.
