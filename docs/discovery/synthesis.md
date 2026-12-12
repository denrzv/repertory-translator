# Synthesis discovery

SQLite UTF-8, user_version 0. Integrity check passed. The file identifies matching methods containing 7.0. Its exact source edition and licensing remain unknown.

| Scope | Rows | RU labels | Gaps | Source characters in gaps | Complete paths |
|---|---:|---:|---:|---:|---:|
| Main chapters 2–42 | 179,041 | 123,723 | 55,318 | 733,583 | 97,989 |
| Old Symptoms | 69,541 | 58,632 | 10,909 | 120,237 | 0 |
| Personal | 1 | 0 | 1 | 16 | 0 |
| Total | 248,583 | 182,355 | 66,228 | 853,836 | 97,989 |

A path requires nonblank text_ru at each node including the root. The built-in RU path view substitutes English for missing labels. Read rubric directly. Count Unicode code points in text once per missing node. Old Symptoms has no remedy links and lacks a localized root. Preserve it as a deferred reference. Sleep has 2,928 labels, 587 gaps, 9,206 gap characters and 2,218 complete paths.

## Adapter checks

- Preserve id, parent_id, chapter_id, level, text, text_ru, comment_ru, text_ru_source, n_children, n_remedies and see_also. Preserve chapter display names independently. No editorial ordinal was established.
- The 43 roots reach depth 12. Parent levels and chapter boundaries reconcile. One native ID occurs in two distinct leaves. Keep both records and isolate the ambiguous link. Use a snapshot-scoped physical key and path digest.
- The 1,787,993 rubric_remedy rows represent 1,069,719 distinct native rubric/remedy pairs. Preserve author_code and flags. Grades span 1–4, with five pairs having more than one grade. Never deduplicate author evidence into a single grade.
- Keep remedy, author, note and rubric_image references in place. Never translate codes or note contents as labels.
- Imported source tags comprise 56,430 path matches, 81,663 parent-and-text matches and 44,262 text matches. They describe provenance, with no assurance of human review.

## Pilot and priority

Use 40 natural gaps and 40 held-out controls in Sleep. Withhold complete path-tagged controls from all hints, memory and cache. Check polarity, timing, omission and consistency independently. Keep the actual selection local. In the main scope the initial top 100 sole gaps total 851 source characters and can complete 6,864 paths. Recompute gains after each batch.
