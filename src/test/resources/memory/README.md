# Memory fixtures

Synthetic JSONL datasets for the translation-memory tests (design D11). They contain no record content from any
real repertory dataset. Rows without `textRu` are gaps.

| File | Dataset | Language | Structure | Cases |
|---|---|---|---|---|
| `mem-a.jsonl` | `mem-a` | `en` | explicit tree | Exact path; same label under another parent (`morning` → `restless`); chapter-and-parent agreement (`difficult` under `first night > waking` and `second night > waking`, gap under `third night > waking`); disagreement at one path (`dreams` → `vivid`); upstream tags `path`, `text`, `parent+text`, an unrecognized tag and no tag (`position` rows); an identical label (`Yawning`) |
| `mem-b.jsonl` | `mem-b` | `en` | explicit tree | Gaps at the same paths as `mem-a` (including the untagged `position > side`) and under another root (`Head > night > restless`), for cross-dataset reuse and policy ownership |
| `mem-de.jsonl` | `mem-de` | `de` | explicit tree | Gaps with the same texts as `mem-a` in another source language |
| `mem-flat.jsonl` | `mem-flat` | `en` | flat path | Flat exact paths, including a flat `Sleep` that must not match a tree root `Sleep` at the exact-path tier |

The Synthesis memory variant is `fixtures/synthesis/patches/memory.sql`, applied on top of the M1 base fixture,
which stays unchanged.
