# Translation strategies

For explicit trees, translate a node label with its original ancestor chain as context. For flat paths use the full string as baseline and benchmark separate chapter context. Never reconstruct native hierarchy from translated punctuation.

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
