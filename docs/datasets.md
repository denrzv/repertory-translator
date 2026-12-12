# Dataset onboarding

No user-owned source files inspected yet. Boericke is first candidate, not an integrated source. Do not assume its edition, count, schema or license matches online copies.

| Dataset | Language | Format | Rights | Status |
|---|---|---|---|---|
| Boericke (candidate) | EN (verify edition) | TBD | TBD | Awaiting local sample |
| Other English repertories | EN | TBD | TBD | Awaiting inventory |
| German repertories | DE | TBD | TBD | Awaiting inventory |

For each dataset capture: ID/title, author/editor, edition/year, language, digital source URL/path, format/encoding, SHA-256, license evidence, permitted processing/redistribution, hierarchy representation, ID stability, remedy code/grade representation, translatable fields and expected counts.

Inspect a small representative sample across hierarchy depths, repeated labels, references, remedy grades and accented characters. Measure exact character count, unique context-aware keys, depth distribution, duplicate IDs, orphan parents, cycles, and unsupported records. Reject invalid graph or explicitly quarantine invalid records before paid calls. Actual format adapters depend on discovery; JSONL is interchange format, not a claim about original format.

Store real source data outside Git; use synthetic fixtures in examples. Source texts are untrusted data and never interpreted as instructions. Do not process patient records. Confirm rights and provider data handling before external calls. Translation export is a sidecar, not an overwrite of the original.
