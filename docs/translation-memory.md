# Translation memory

Build a portable, versioned resource with evidence, language pair, permissions, source and context hashes, glossary version and candidate lineage. Retain conflicting wordings and support counts. Reimport of the same bundle is idempotent. Scope use to the permitted source and purpose. Export may narrow permissions and must never broaden them.

| Match | Policy |
|---|---|
| Exact path and text | Eligible for reuse with trusted, current, unambiguous evidence |
| Chapter, parent and text | Require a tested agreement rule and compatible context |
| Parent and text | Suggest and independently check |
| Text alone | Offer hints only, including competing forms |
| No evidence | Leave pending offline or use an authorized provider |

Fuzzy and semantic retrieval are deferred. Record origin, match method and quality separately. Imported labels retain their literal upstream tags. Do not promote agreement to human approval. Exclude rejected, flagged, stale or circular evidence from automatic use. Invalidate dependents on evidence changes and preview the affected row keys.

A glossary contains approved, versioned terminology with context constraints. Extraction proposes candidates and frequencies only. A request cache avoids repeated provider work when the full request, provider, model, glossary, language pair, policy and permission scope match. Cache hits do not count as independent evidence.
