# Planning fixtures

Synthetic files for the translation-planning tests (design D11). They contain no record content from any real
repertory dataset, and every price is fictitious.

| File | Contents |
|---|---|
| `plan-tree.jsonl` | Dataset `plan`, `en`, explicit tree. Rows without `textRu` are gaps. Cases: the PRD "existing localization" example (`Mind` labeled, `anxiety` gap, `night` labeled below it); two gaps on one path (`stitching pain` and `stitching pain, night`, with the labeled sibling `stitching pain, morning`, also used by the glossary preview); a chain with three gaps and a labeled leaf (`Sleep` > `restless` > `waking` > `frequent` > `early`, chapter 5); a gap ancestor outside a subtree selection and siblings sharing context (`Back` > `pain`, `stiffness`); integer and text native IDs that render alike (`40` and `"40"`); duplicate native IDs (`"60"`) with a quarantined subtree below them. |
| `profile-full.json` | All three roles: translation priced per character over `SOURCE` and `CONTEXT`, verification and repair priced per token. |
| `profile-malformed.json` | A price given as a JSON number instead of a decimal string; rejected with exit code 3. |

The rights-restricted memory case reuses `src/test/resources/memory/mem-a.jsonl`, imported with
`--rights external-processing=denied --rights cross-dataset-reuse=permitted`, and `mem-b.jsonl` imported with
`external-processing=permitted`: the evidence may be used for `mem-b`, but its forms are never transmitted as hints,
and remote verification of reused forms is blocked.

`examples/estimate-profile.example.json` is the documented example. Its provider and model names are placeholders
and its `note` marks every price as fictitious.
